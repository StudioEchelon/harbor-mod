package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * GROTTES AQUATIQUES — le plancher océanique des mondes-radeau
 * ({@code harbor:raft/<uuid>}) n'est plus une dalle morte : on y creuse des
 * réseaux de tunnels sinueux, ponctués de salles, de POCHES D'AIR où l'on
 * reprend son souffle, de géodes d'améthyste, de veines de minerai en paroi et
 * de coffres cachés. Le fond est à 40 blocs sous la houle : il faut vraiment
 * plonger, et c'est enfin payant.
 *
 * <h2>Coupe du superflat radeau</h2>
 * <pre>
 *   320        bedrock
 *   321..328   deepslate      ← minerais « profonds »
 *   329..338   stone
 *   339..341   gravier        ← JAMAIS creusé (blocs qui tombent)
 *   342..343   sable          ← percé uniquement par la cheminée d'entrée
 *   344..383   eau (40 blocs)
 *   384        premier Y d'air (surface)
 * </pre>
 *
 * <h2>Perf — la leçon du projet : AUCUN scan global</h2>
 * <ul>
 *   <li>Placement 100 % déterministe par grille de cellules hachée avec la
 *       seed du monde : un chunk « élu » par cellule de {@value #CELL}×{@value #CELL}
 *       chunks. Le test au chargement de chunk coûte UN hachage.</li>
 *   <li>Aucun balayage périodique de blocs, aucun {@code getBlockState} en
 *       masse : le plan est calculé en mémoire (pure arithmétique) puis posé
 *       par tranches de {@value #BLOCKS_PER_TICK} blocs/tick, flags {@code 2|16}
 *       (ni notification de voisin, ni tick de fluide → l'eau posée est une
 *       source figée, elle ne « coule » pas).</li>
 *   <li>File bornée ({@value #QUEUE_CAP}), au plus {@value #MAX_BUILDING}
 *       chantiers simultanés, et rien ne démarre sans joueur à portée.</li>
 * </ul>
 *
 * <h2>Idempotence</h2>
 * La cheminée d'entrée remplace le sable de la colonne centrale (y=343) par de
 * l'eau : {@code build()} sonde ce bloc et n'ouvre un chantier que s'il est
 * ENCORE du sable. Cette colonne est posée EN DERNIER — un serveur coupé en
 * plein chantier laisse donc le site « non marqué » et il se reconstruit
 * proprement (le plan étant déterministe, la repose écrase à l'identique).
 */
public final class SeaCaves {

    // ── grille d'élection ──────────────────────────────────────────────
    /** côté d'une cellule, en chunks. */
    private static final int CELL = 5;
    /** probabilité qu'une cellule porte un réseau. */
    private static final float CHANCE = 0.33f;
    /** marge intérieure de la cellule (le chunk élu n'est jamais sur le bord). */
    private static final int MARGIN = 1;
    private static final long SALT = 0x5EA0CA7EL;
    /** distance minimale au centre du monde : la bordure de départ fait 50×50
     *  (demi-côté 25), donc une grotte à 24 blocs est atteignable IMMÉDIATEMENT. */
    private static final int MIN_DIST = 24;

    // ── coupe verticale ────────────────────────────────────────────────
    private static final int SEA_FLOOR_Y = 343;   // dernier bloc solide (sable)
    private static final int GRAVEL_Y = 339;      // premier bloc de gravier
    private static final int DEEPSLATE_TOP = 328; // 321..328 = deepslate
    /** plafond des galeries NOYÉES : tout ce qui est ≤ ce Y est posé en EAU. */
    private static final int WATER_TOP = 334;
    /** plafond des poches d'AIR (338 reste de la pierre : c'est le toit). */
    private static final int AIR_TOP = 337;
    /** plancher de creusement (bedrock 320 + une couche de deepslate gardée). */
    private static final int DIG_FLOOR = 323;
    /** demi-emprise horizontale d'un réseau (reste dans les 3×3 chunks chargés). */
    private static final int MAX_R = 20;

    // ── budget ─────────────────────────────────────────────────────────
    private static final int QUEUE_CAP = 48;
    private static final int BLOCKS_PER_TICK = 256;
    private static final int MAX_BUILDING = 2;

    private record Pending(ServerWorld world, BlockPos center) {}

    /** chantier en cours, posé par tranches. */
    private static final class Build {
        ServerWorld world;
        List<Map.Entry<BlockPos, BlockState>> blocks;
        int idx = 0;
        List<BlockPos> chests;
        long seed;
    }

    private static final Queue<Pending> QUEUE = new ArrayDeque<>();
    private static final List<Build> BUILDING = new ArrayList<>();
    private static final Set<String> QUEUED = new HashSet<>();

    private SeaCaves() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!isRaftWorld(world)) return;
            ChunkPos cp = chunk.getPos();
            ChunkPos elect = chosen(world.getSeed(), Math.floorDiv(cp.x, CELL), Math.floorDiv(cp.z, CELL));
            if (elect == null || elect.x != cp.x || elect.z != cp.z) return;
            BlockPos center = new BlockPos(elect.getStartX() + 8, 0, elect.getStartZ() + 8);
            if (Math.hypot(center.getX(), center.getZ()) < MIN_DIST) return;
            String key = world.getRegistryKey().getValue() + "|" + center.getX() + "|" + center.getZ();
            if (QUEUED.contains(key) || QUEUE.size() >= QUEUE_CAP) return;
            QUEUED.add(key);
            QUEUE.add(new Pending(world, center));
        });

        Perf.tick("grottes-marines", srv -> {
            if (!QUEUE.isEmpty() && BUILDING.size() < MAX_BUILDING) {
                Pending p = QUEUE.poll();
                String key = p.world.getRegistryKey().getValue() + "|" + p.center.getX() + "|" + p.center.getZ();
                if (srv.getWorld(p.world.getRegistryKey()) != p.world) {
                    QUEUED.remove(key);            // monde déchargé : re-éligible au retour
                } else if (!NearPlayer.within(p.world, p.center.getX(), p.center.getZ(), 192)) {
                    if (QUEUE.size() < QUEUE_CAP) QUEUE.add(p);   // on GARDE le site en file
                } else if (!p.world.isChunkLoaded(p.center.getX() >> 4, p.center.getZ() >> 4)) {
                    QUEUED.remove(key);
                } else {
                    build(p.world, p.center);
                }
            }
            tickBuild();
        });
    }

    private static boolean isRaftWorld(ServerWorld w) {
        Identifier id = w.getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }

    /** chunk élu de la cellule (cellX,cellZ), ou null si la cellule est vide. */
    private static ChunkPos chosen(long worldSeed, int cellX, int cellZ) {
        long seed = worldSeed ^ SALT ^ (cellX * 341873128712L + cellZ * 132897987541L);
        Random rnd = Random.create(seed);
        if (rnd.nextFloat() > CHANCE) return null;
        int span = CELL - 2 * MARGIN;
        return new ChunkPos(cellX * CELL + MARGIN + rnd.nextInt(span),
                            cellZ * CELL + MARGIN + rnd.nextInt(span));
    }

    private static void tickBuild() {
        int budget = BLOCKS_PER_TICK;
        while (budget > 0 && !BUILDING.isEmpty()) {
            Build b = BUILDING.get(0);
            int end = Math.min(b.blocks.size(), b.idx + budget);
            budget -= end - b.idx;
            for (; b.idx < end; b.idx++) {
                var e = b.blocks.get(b.idx);
                BlockPos pos = e.getKey();
                if (!b.world.isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) continue;
                b.world.setBlockState(pos, e.getValue(), 2 | 16);
            }
            if (b.idx >= b.blocks.size()) {
                Random rnd = Random.create(b.seed ^ 0xC0FFEEL);
                for (BlockPos p : b.chests) fillChest(b.world, p, rnd);
                BUILDING.remove(0);
            }
        }
    }

    private static void build(ServerWorld world, BlockPos c) {
        // SONDE D'IDEMPOTENCE : la colonne centrale du plancher est encore du
        // sable ⇒ le réseau n'a jamais été creusé ici.
        if (!world.getBlockState(new BlockPos(c.getX(), SEA_FLOOR_Y, c.getZ())).isOf(Blocks.SAND)) return;

        List<BlockPos> chests = new ArrayList<>();
        @SuppressWarnings("unchecked")
        Map<BlockPos, BlockState>[] box = new Map[1];
        Perf.time("grottes-marines-plan", () -> box[0] = plan(world, c, chests));

        Build b = new Build();
        b.world = world;
        b.blocks = new ArrayList<>(box[0].entrySet());
        b.chests = chests;
        b.seed = c.asLong();
        BUILDING.add(b);
    }

    // ══════════════════════════════════════════════════════════════════
    //  PLAN (pure arithmétique — aucun accès monde)
    // ══════════════════════════════════════════════════════════════════
    private static Map<BlockPos, BlockState> plan(ServerWorld world, BlockPos c, List<BlockPos> chestsOut) {
        Random rnd = Random.create(world.getSeed() ^ c.asLong() ^ SALT);
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        Set<Long> carved = new HashSet<>();          // cellules VIDÉES (eau ou air)
        List<int[]> chambers = new ArrayList<>();    // {x, y, z, rayon, pocheDAir}

        // ── 1. réseau de galeries : marche aléatoire bornée ─────────────
        double ang = rnd.nextFloat() * Math.PI * 2;
        double px = c.getX(), pz = c.getZ();
        int py = WATER_TOP - 1 - rnd.nextInt(3);
        // raccord vertical avec la cheminée d'entrée : sans lui, une galerie qui
        // démarre bas laisserait le puits borgne (grotte inaccessible).
        tube(carved, c, c.getX(), WATER_TOP, c.getZ(), c.getX(), py, c.getZ(), 1.7);
        int segments = 4 + rnd.nextInt(3);
        for (int s = 0; s < segments; s++) {
            ang += (rnd.nextFloat() - 0.5) * 2.2;
            int len = 7 + rnd.nextInt(8);
            int ny = clamp(py + rnd.nextInt(9) - 4, DIG_FLOOR + 1, WATER_TOP);
            double r = 1.5 + rnd.nextFloat() * 0.9;
            double ex = px + Math.cos(ang) * len, ez = pz + Math.sin(ang) * len;
            // repli sur les bords : on reste dans les 3×3 chunks du site
            if (Math.abs(ex - c.getX()) > MAX_R) { ang = Math.PI - ang; ex = px + Math.cos(ang) * len; }
            if (Math.abs(ez - c.getZ()) > MAX_R) { ang = -ang; ez = pz + Math.sin(ang) * len; }
            tube(carved, c, px, py, pz, ex, ny, ez, r);
            px = ex; pz = ez; py = ny;
            // une salle un segment sur deux (la dernière est toujours une salle)
            if (s % 2 == 1 || s == segments - 1) {
                chambers.add(new int[]{(int) Math.round(px), py, (int) Math.round(pz), 3 + rnd.nextInt(2), 0});
            }
        }

        // ── 2. salles + POCHES D'AIR ────────────────────────────────────
        // Une poche d'air = une salle prolongée par une cheminée dont la voûte
        // monte AU-DESSUS de la nappe (WATER_TOP). L'eau posée est une SOURCE :
        // elle ne remonte jamais, l'air reste donc piégé sous la roche. Interdite
        // près du puits d'entrée (l'eau du puits communiquerait latéralement).
        int pockets = 0;
        for (int[] ch : chambers) {
            boolean pocket = pockets < 2
                    && Math.hypot(ch[0] - c.getX(), ch[2] - c.getZ()) > 12
                    && rnd.nextFloat() < 0.75f;
            if (pocket) { pockets++; ch[4] = 1; dome(carved, c, ch[0], ch[1], ch[2], ch[3]); }
            else blob(carved, c, ch[0], ch[1], ch[2], ch[3]);
        }
        // GARANTIE : tout réseau possède au moins une poche d'air (sans elle, la
        // plongée reste une course d'apnée sans répit — et le coffre au sec
        // n'existerait pas). On déporte la dernière salle assez loin du puits.
        if (pockets == 0 && !chambers.isEmpty()) {
            int[] ch = chambers.get(chambers.size() - 1);
            double a = rnd.nextFloat() * Math.PI * 2;
            ch[0] = c.getX() + (int) Math.round(Math.cos(a) * 15);
            ch[2] = c.getZ() + (int) Math.round(Math.sin(a) * 15);
            ch[1] = clamp(ch[1], DIG_FLOOR + 2, WATER_TOP - 1);
            ch[4] = 1;
            tube(carved, c, px, py, pz, ch[0], ch[1], ch[2], 1.7);
            dome(carved, c, ch[0], ch[1], ch[2], ch[3]);
        }

        // ── 3. matérialisation : eau sous la nappe, air au-dessus ───────
        for (long key : carved) {
            BlockPos p = BlockPos.fromLong(key);
            out.put(p, p.getY() > WATER_TOP ? Blocks.CAVE_AIR.getDefaultState() : Blocks.WATER.getDefaultState());
        }

        // ── 4. veines de minerai EN PAROI (visibles depuis la galerie) ──
        List<BlockPos> walls = new ArrayList<>();
        for (long key : carved) {
            BlockPos p = BlockPos.fromLong(key);
            for (Direction d : Direction.values()) {
                BlockPos w = p.offset(d);
                if (carved.contains(w.asLong())) continue;
                if (w.getY() < DIG_FLOOR - 1 || w.getY() >= GRAVEL_Y) continue;   // ni bedrock ni gravier
                walls.add(w);
            }
        }
        int veins = 10 + rnd.nextInt(9);
        for (int i = 0; i < veins && !walls.isEmpty(); i++) {
            BlockPos w = walls.get(rnd.nextInt(walls.size()));
            Block ore = oreFor(rnd, w.getY());
            int size = 1 + rnd.nextInt(3);
            for (int k = 0; k < size; k++) {
                BlockPos q = k == 0 ? w : w.add(rnd.nextInt(3) - 1, rnd.nextInt(3) - 1, rnd.nextInt(3) - 1);
                if (carved.contains(q.asLong())) continue;
                if (q.getY() < DIG_FLOOR - 1 || q.getY() >= GRAVEL_Y) continue;
                out.put(q, ore.getDefaultState());
            }
        }

        // ── 5. géodes d'améthyste + butin dans les salles ───────────────
        for (int[] ch : chambers) {
            boolean pocket = ch[4] == 1;
            int r = ch[3];
            geode(out, carved, rnd, ch[0], ch[1], ch[2], r);
            if (pocket) {
                // îlot de pierre au ras de l'eau + coffre AU SEC dans la poche
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        out.put(new BlockPos(ch[0] + dx, WATER_TOP, ch[2] + dz), Blocks.COBBLESTONE.getDefaultState());
                    }
                }
                BlockPos chest = new BlockPos(ch[0], WATER_TOP + 1, ch[2]);
                out.put(chest, Blocks.CHEST.getDefaultState()
                        .with(Properties.HORIZONTAL_FACING, Direction.NORTH));
                chestsOut.add(chest);
                out.put(chest.offset(Direction.EAST), Blocks.AMETHYST_CLUSTER.getDefaultState());
            } else if (rnd.nextFloat() < 0.45f) {
                // coffre noyé sur un socle de pierre, au fond de la salle
                BlockPos plinth = new BlockPos(ch[0], Math.max(DIG_FLOOR, ch[1] - r + 1), ch[2]);
                out.put(plinth, Blocks.COBBLESTONE.getDefaultState());
                BlockPos chest = plinth.up();
                out.put(chest, Blocks.CHEST.getDefaultState()
                        .with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
                chestsOut.add(chest);
            }
        }

        // ── 6. CHEMINÉE D'ENTRÉE (posée EN DERNIER : c'est le marqueur) ─
        // Collier de pierre autour du puits : il retient le gravier (339..341) et
        // le sable (342..343), qui tomberaient sinon au premier update de voisin.
        for (int y = GRAVEL_Y; y <= SEA_FLOOR_Y; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 <= 2 || d2 > 8) continue;
                    out.put(new BlockPos(c.getX() + dx, y, c.getZ() + dz), Blocks.STONE.getDefaultState());
                }
            }
        }
        // margelle visible sur le fond : deux assises + trois cheminées basses
        for (int y = SEA_FLOOR_Y + 1; y <= SEA_FLOOR_Y + 2; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 < 4 || d2 > 8) continue;
                    out.put(new BlockPos(c.getX() + dx, y, c.getZ() + dz),
                            (dx + dz) % 2 == 0 ? Blocks.COBBLESTONE.getDefaultState()
                                               : Blocks.MOSSY_COBBLESTONE.getDefaultState());
                }
            }
        }
        for (int i = 0; i < 3; i++) {
            double a = i * (Math.PI * 2 / 3) + 0.4;
            int x = c.getX() + (int) Math.round(Math.cos(a) * 2);
            int z = c.getZ() + (int) Math.round(Math.sin(a) * 2);
            for (int y = SEA_FLOOR_Y + 3; y <= SEA_FLOOR_Y + 4 + rnd.nextInt(2); y++) {
                out.put(new BlockPos(x, y, z), Blocks.COBBLESTONE.getDefaultState());
            }
        }
        // le puits lui-même (le bloc central à 343 est LE témoin d'idempotence)
        for (int y = WATER_TOP + 1; y <= SEA_FLOOR_Y; y++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx * dx + dz * dz > 2) continue;
                    out.put(new BlockPos(c.getX() + dx, y, c.getZ() + dz), Blocks.WATER.getDefaultState());
                }
            }
        }
        return out;
    }

    // ── primitives de creusement ───────────────────────────────────────
    /** galerie cylindrique entre deux points (échantillonnée tous les ½ bloc). */
    private static void tube(Set<Long> carved, BlockPos c, double x0, double y0, double z0,
                             double x1, double y1, double z1, double r) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int steps = (int) Math.max(2, Math.hypot(Math.hypot(dx, dz), dy) * 2);
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            sphere(carved, c, x0 + dx * t, y0 + dy * t, z0 + dz * t, r, WATER_TOP);
        }
    }

    /** salle NOYÉE (sphère aplatie), entièrement sous la nappe. */
    private static void blob(Set<Long> carved, BlockPos c, int x, int y, int z, int r) {
        sphere(carved, c, x, y, z, r, WATER_TOP);
    }

    /**
     * POCHE D'AIR : salle noyée + cheminée verticale + coupole qui se referme
     * de {@link #WATER_TOP} à {@link #AIR_TOP}. Au-dessus, y=338 reste de la
     * pierre intacte : c'est le TOIT de la poche (on ne creuse jamais le
     * gravier, il tomberait). Latéralement, la coupole est enfermée dans la
     * roche vierge — l'air ne peut donc pas fuir et l'eau ne peut pas entrer.
     */
    private static void dome(Set<Long> carved, BlockPos c, int x, int y, int z, int r) {
        sphere(carved, c, x, y, z, r, WATER_TOP);                       // salle noyée
        tube(carved, c, x, y, z, x, WATER_TOP, z, 1.7);                 // cheminée d'accès
        for (int yy = WATER_TOP; yy <= AIR_TOP; yy++) {
            double rr = yy == WATER_TOP ? r : r - (yy - WATER_TOP) * 0.9;
            if (rr < 1.0) rr = 1.0;
            int ri = (int) Math.ceil(rr);
            for (int dx = -ri; dx <= ri; dx++) {
                for (int dz = -ri; dz <= ri; dz++) {
                    if (dx * dx + dz * dz > rr * rr) continue;
                    if (Math.abs(x + dx - c.getX()) > MAX_R || Math.abs(z + dz - c.getZ()) > MAX_R) continue;
                    carved.add(BlockPos.asLong(x + dx, yy, z + dz));
                }
            }
        }
    }

    /** sphère aplatie (0,75 en Y), bornée en hauteur et en emprise horizontale. */
    private static void sphere(Set<Long> carved, BlockPos c, double x, double y, double z, double r, int yMax) {
        int ri = (int) Math.ceil(r);
        for (int dx = -ri; dx <= ri; dx++) {
            for (int dy = -ri; dy <= ri; dy++) {
                for (int dz = -ri; dz <= ri; dz++) {
                    if (dx * dx + dy * dy * 1.8 + dz * dz > r * r) continue;
                    int px = (int) Math.round(x) + dx, py = (int) Math.round(y) + dy, pz = (int) Math.round(z) + dz;
                    if (py < DIG_FLOOR || py > yMax) continue;
                    if (c != null && (Math.abs(px - c.getX()) > MAX_R || Math.abs(pz - c.getZ()) > MAX_R)) continue;
                    carved.add(BlockPos.asLong(px, py, pz));
                }
            }
        }
    }

    /** géode : amas d'améthyste sur le plancher de la salle (seule lumière du réseau). */
    private static void geode(Map<BlockPos, BlockState> out, Set<Long> carved, Random rnd,
                              int x, int y, int z, int r) {
        int n = 4 + rnd.nextInt(6);
        for (int i = 0; i < n; i++) {
            int px = x + rnd.nextInt(2 * r + 1) - r;
            int pz = z + rnd.nextInt(2 * r + 1) - r;
            int py = Math.max(DIG_FLOOR, y - r + rnd.nextInt(2));
            if (!carved.contains(BlockPos.asLong(px, py, pz))) continue;
            out.put(new BlockPos(px, py, pz), (rnd.nextFloat() < 0.25f
                    ? Blocks.BUDDING_AMETHYST : Blocks.AMETHYST_BLOCK).getDefaultState());
            BlockPos up = new BlockPos(px, py + 1, pz);
            if (!carved.contains(up.asLong())) continue;
            out.put(up, Blocks.AMETHYST_CLUSTER.getDefaultState()
                    .with(Properties.WATERLOGGED, up.getY() <= WATER_TOP));
        }
    }

    // ── minerais ───────────────────────────────────────────────────────
    /** tirage de paroi : plus généreux que le semis de fond (c'est la récompense
     *  de la plongée), variante deepslate sous y=329. */
    private static Block oreFor(Random rnd, int y) {
        float r = rnd.nextFloat();
        if (r >= 0.91f) {
            var sets = gg.echelon.harbor.HarborOres.SETS;
            return sets.isEmpty() ? Blocks.LAPIS_ORE : sets.get(rnd.nextInt(sets.size())).ore();
        }
        if (r >= 0.87f) return gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE;
        Block b;
        if (r < 0.22f) b = Blocks.COAL_ORE;
        else if (r < 0.40f) b = Blocks.COPPER_ORE;
        else if (r < 0.58f) b = Blocks.IRON_ORE;
        else if (r < 0.68f) b = Blocks.GOLD_ORE;
        else if (r < 0.76f) b = Blocks.REDSTONE_ORE;
        else if (r < 0.83f) b = Blocks.LAPIS_ORE;
        else b = Blocks.DIAMOND_ORE;
        return y <= DEEPSLATE_TOP ? deepVariant(b) : b;
    }

    private static Block deepVariant(Block ore) {
        if (ore == Blocks.COAL_ORE) return Blocks.DEEPSLATE_COAL_ORE;
        if (ore == Blocks.COPPER_ORE) return Blocks.DEEPSLATE_COPPER_ORE;
        if (ore == Blocks.IRON_ORE) return Blocks.DEEPSLATE_IRON_ORE;
        if (ore == Blocks.GOLD_ORE) return Blocks.DEEPSLATE_GOLD_ORE;
        if (ore == Blocks.REDSTONE_ORE) return Blocks.DEEPSLATE_REDSTONE_ORE;
        if (ore == Blocks.DIAMOND_ORE) return Blocks.DEEPSLATE_DIAMOND_ORE;
        if (ore == Blocks.LAPIS_ORE) return Blocks.DEEPSLATE_LAPIS_ORE;
        return ore;
    }

    /** butin de fond : outillage de plongée, minerais bruts, une gemme parfois. */
    private static void fillChest(ServerWorld world, BlockPos p, Random rnd) {
        if (!(world.getBlockEntity(p) instanceof net.minecraft.inventory.Inventory inv)) return;
        if (inv.size() < 27) return;
        inv.setStack(11, new ItemStack(Items.RAW_IRON, 3 + rnd.nextInt(7)));
        inv.setStack(13, new ItemStack(Items.COAL, 4 + rnd.nextInt(9)));
        inv.setStack(15, new ItemStack(Items.AMETHYST_SHARD, 2 + rnd.nextInt(5)));
        if (rnd.nextFloat() < 0.55f) inv.setStack(9, new ItemStack(Items.RAW_GOLD, 1 + rnd.nextInt(4)));
        if (rnd.nextFloat() < 0.40f) inv.setStack(17, new ItemStack(Items.LAPIS_LAZULI, 3 + rnd.nextInt(6)));
        if (rnd.nextFloat() < 0.30f) inv.setStack(4, new ItemStack(Items.DIAMOND, 1 + rnd.nextInt(2)));
        if (rnd.nextFloat() < 0.25f) inv.setStack(6, new ItemStack(Items.NAUTILUS_SHELL, 1));
        if (rnd.nextFloat() < 0.30f) {
            inv.setStack(20, new ItemStack(gg.echelon.harbor.HarborBlocks.ECHELONIUM, 1 + rnd.nextInt(2)));
        }
        if (rnd.nextFloat() < 0.28f && !gg.echelon.harbor.HarborOres.SETS.isEmpty()) {
            var set = gg.echelon.harbor.HarborOres.SETS.get(
                    rnd.nextInt(gg.echelon.harbor.HarborOres.SETS.size()));
            inv.setStack(22, new ItemStack(set.raw(), 1 + rnd.nextInt(3)));
        }
        inv.markDirty();
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : Math.min(v, hi);
    }
}
