package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * LE MONDE À EXPLORER : grandes îles (palmiers/bambou + coffres enterrés),
 * villages flottants (pontons + marchand), ruines érodées qui émergent de
 * l'eau, grandes épaves de navires (échouées au fond ou flottantes).
 *
 * Tout est généré PAR CODE (aucune structure NBT), déterministe par
 * seed+cellule, via une queue budget-limitée (max ~40 blocs/tick) déclenchée
 * au chunk-load — même pattern que {@link Islands}/{@link SeaFloorRelief}.
 * Les parcelles joueurs (spirale 512 de {@link Rafts}) sont exclues.
 */
public final class OceanStructures {

    // ── types & densités (cellules en CHUNKS) ─────────────────────────
    private static final int T_ISLAND = 0, T_VILLAGE = 1, T_RUIN = 2, T_WRECK = 3;
    private static final int[] CELL = {24, 40, 12, 14};
    private static final float[] CHANCE = {0.85f, 0.75f, 0.65f, 0.60f};
    private static final long[] SALT = {0x15AA7DL, 0xF10A7L, 0x2417L, 0x5A11L};
    /** rayon d'exclusion autour des parcelles joueurs. */
    private static final int PLOT_GUARD = 48;
    private static final int BLOCKS_PER_TICK = 40;

    private static final class Task {
        ServerWorld world;
        BlockPos origin;          // ancre (y = 0, résolu au 1er tick)
        int type;
        List<Map.Entry<BlockPos, BlockState>> blocks;   // plan trié bas→haut
        List<BlockPos> chests = new ArrayList<>();
        int idx = 0;
        boolean planned = false;
    }

    private static final ArrayDeque<Task> QUEUE = new ArrayDeque<>();
    /** plafond dur du registre de sites : borne la mémoire ET le coût du balayage
     *  de découverte. Auto-réparant : un chunk rechargé ré-insère son site, et
     *  {@link #SEEN} empêche toute ré-annonce, donc l'éviction LRU est sans effet
     *  visible. */
    private static final int SITES_CAP = 2048;
    /** sites connus (pos → type) pour l'annonce de découverte. Éviction du plus
     *  ancien au-delà du plafond (LinkedHashMap en ordre d'accès). */
    private static final Map<Long, Integer> SITES = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Integer> eldest) {
            return size() > SITES_CAP;
        }
    };
    private static final Map<UUID, Set<Long>> SEEN = new HashMap<>();

    private OceanStructures() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            ChunkPos cp = chunk.getPos();
            for (int type = 0; type < 4; type++) {
                BlockPos site = siteInCell(world, type,
                        Math.floorDiv(cp.x, CELL[type]), Math.floorDiv(cp.z, CELL[type]));
                if (site == null || (site.getX() >> 4) != cp.x || (site.getZ() >> 4) != cp.z) continue;
                if (Rafts.nearPlot(site.getX(), site.getZ(), PLOT_GUARD)) continue;
                if (Math.abs(site.getX()) < 160 && Math.abs(site.getZ()) < 160) continue; // spawn
                SITES.putIfAbsent(site.asLong(), type);
                if (QUEUE.size() < 128) {
                    Task t = new Task();
                    t.world = world;
                    t.origin = site;
                    t.type = type;
                    QUEUE.add(t);
                }
            }
        });
        // PERF/mémoire : purge l'ensemble « vu » d'un joueur qui se déconnecte
        // (sinon il s'accumulerait pour toute la durée de vie du serveur).
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> SEEN.remove(handler.player.getUuid()));
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("structures", () -> {
            tickBuild();
            if (srv.getTicks() % 40 == 0) tickDiscovery(srv);
        }));
    }

    /** position du site de la cellule (déterministe), ou null. */
    private static BlockPos siteInCell(ServerWorld world, int type, int cellX, int cellZ) {
        long seed = world.getSeed() ^ SALT[type]
                ^ (cellX * 341873128712L) ^ (cellZ * 132897987541L);
        Random rnd = Random.create(seed);
        if (rnd.nextFloat() > CHANCE[type]) return null;
        int c = CELL[type];
        int chX = cellX * c + 2 + rnd.nextInt(Math.max(1, c - 4));
        int chZ = cellZ * c + 2 + rnd.nextInt(Math.max(1, c - 4));
        return new BlockPos(chX * 16 + 8, 0, chZ * 16 + 8);
    }

    // ── construction budget-limitée ───────────────────────────────────
    private static void tickBuild() {
        int budget = BLOCKS_PER_TICK;
        // PERF — plafond de PLANIFICATIONS par tick. Un plan qui échoue (site déjà
        // construit, pas d'eau) ne consommait AUCUN budget : la boucle enchaînait
        // donc jusqu'à 128 plans d'île sur un seul tick. 1 max.
        int plans = 1;
        while (budget > 0 && !QUEUE.isEmpty()) {
            Task t = QUEUE.peek();
            if (!t.planned) {
                if (plans <= 0) return;
                plans--;
                QUEUE.poll();
                // seulement près d'un joueur : pas d'avalanche de génération
                // proximité HORIZONTALE (voir NearPlayer : la variante 3D ne matchait jamais)
                if (!NearPlayer.within(t.world, t.origin.getX(), t.origin.getZ(), 256)) {
                    continue;   // abandonné — reproposé au prochain chunk-load
                }
                if (!t.world.isChunkLoaded(t.origin.getX() >> 4, t.origin.getZ() >> 4)) continue;
                // sous-bloc le plus coûteux du système : le plan d'une île fait
                // encore ~9 000 entrées + un tri, sur un seul tick. Mesuré à part.
                final Task ft = t;
                final boolean[] ok = new boolean[1];
                Perf.time("struct-plan", () -> ok[0] = plan(ft));
                if (!ok[0]) continue;        // déjà construit ou pas d'eau
                t.planned = true;
                QUEUE.addFirst(t);
                continue;
            }
            int end = Math.min(t.blocks.size(), t.idx + budget);
            budget -= end - t.idx;
            for (; t.idx < end; t.idx++) {
                var e = t.blocks.get(t.idx);
                BlockPos p = e.getKey();
                if (!t.world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) continue;
                t.world.setBlockState(p, e.getValue(), 2 | 16);
            }
            if (t.idx >= t.blocks.size()) {
                QUEUE.poll();
                finish(t);
            }
        }
    }

    /** top de l'eau (y du dernier bloc d'eau), ou -9999. */
    private static int waterTop(ServerWorld world, int x, int z) {
        // surface réelle par monde (getSeaLevel = -63 en dur sur les générateurs plats)
        int s = Rafts.seaSurfaceY(world);
        for (int y = s; y >= s - 9; y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (world.getFluidState(p).isIn(FluidTags.WATER)) return y;
        }
        return -9999;
    }

    /** fond marin (dernier bloc solide sous l'eau), ou -9999. */
    private static int seaFloor(ServerWorld world, int x, int z) {
        // PERF : départ au haut de la BANDE DE FOND connue (-10) et non au sommet
        // de la colonne (384) — 448 itérations (getFluidState + getBlockState +
        // isSolidBlock + un BlockPos alloué) → ≤ 54. cf. SeaFloorRelief.SCAN_TOP.
        BlockPos.Mutable p = new BlockPos.Mutable();
        for (int y = Math.min(world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, x, z),
                SeaFloorRelief.SCAN_TOP); y >= world.getBottomY(); y--) {
            p.set(x, y, z);
            if (!world.getFluidState(p).isIn(FluidTags.WATER)
                    && world.getBlockState(p).isSolidBlock(world, p)) return y;
        }
        return -9999;
    }

    /** clé compacte X/Z pour l'indexation des colonnes (évite les scans linéaires). */
    private static long xzKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** construit le plan de blocs (trié bas→haut). false = skip (déjà fait). */
    private static boolean plan(Task t) {
        ServerWorld w = t.world;
        int surf = waterTop(w, t.origin.getX(), t.origin.getZ());
        if (surf == -9999 && t.type != T_WRECK) return false;
        Random rnd = Random.create(w.getSeed() ^ SALT[t.type] ^ t.origin.asLong());

        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        BlockPos c = new BlockPos(t.origin.getX(), surf, t.origin.getZ());
        boolean fresh = switch (t.type) {
            case T_ISLAND -> planIsland(w, c, rnd, out, t.chests);
            case T_VILLAGE -> planVillage(w, c, rnd, out, t.chests);
            case T_RUIN -> planRuin(w, c, rnd, out, t.chests);
            default -> planWreck(w, t.origin, surf, rnd, out, t.chests);
        };
        if (!fresh || out.isEmpty()) return false;
        List<Map.Entry<BlockPos, BlockState>> list = new ArrayList<>(out.entrySet());
        list.sort(java.util.Comparator.comparingInt(e -> e.getKey().getY()));   // émerge bas→haut
        t.blocks = list;
        return true;
    }

    private static void finish(Task t) {
        Random rnd = Random.create(t.world.getSeed() ^ SALT[t.type] ^ t.origin.asLong() ^ 0xC0FFEEL);
        for (BlockPos p : t.chests) fillChest(t.world, p, t.type, rnd);
        if (t.type == T_VILLAGE) spawnMerchant(t.world, t.origin);
    }

    // ══ 1. GRANDES ÎLES ═══════════════════════════════════════════════
    private static boolean planIsland(ServerWorld w, BlockPos c, Random rnd,
                                      Map<BlockPos, BlockState> out, List<BlockPos> chests) {
        int surf = c.getY();
        // sonde « déjà construit » : le sommet du dôme au centre
        BlockPos probe = c.up(2);
        if (w.getBlockState(probe).isSolidBlock(w, probe)) return false;

        // PERF — rayon ramené de 20-35 à 13-20 (diamètre 26-40 au lieu de 40-70).
        // À R=35 le plan contenait ~50 000 entrées : construites d'un coup dans
        // plan() (LinkedHashMap + tri d'une liste de 50 000) = pic franc sur UN
        // tick, puis 50 000 / 40 = 1 250 ticks (1 min) à poser, pendant lesquels
        // la file bloque villages/ruines/épaves. À R=20 : ~9 000 entrées (-80 %).
        int R = 13 + rnd.nextInt(8);
        boolean bambooIsle = rnd.nextFloat() < 0.30f;    // variante « île bambou »
        int peak = 4 + R / 6;

        List<BlockPos> grassTops = new ArrayList<>();
        // index X/Z des sommets d'herbe : l'ancrage des tiges de bambou faisait un
        // balayage LINÉAIRE de grassTops (jusqu'à 5 000 entrées) pour CHAQUE tige,
        // soit ~500 000 comparaisons par île. HashSet → O(1).
        Map<Long, BlockPos> grassAt = new HashMap<>();
        for (int dx = -R; dx <= R; dx++) {
            for (int dz = -R; dz <= R; dz++) {
                double d = Math.hypot(dx, dz) / R;
                if (d > 1) continue;
                double dome = Math.cos(d * Math.PI / 2);
                double n = noise(w.getSeed() ^ 0x11EL, c.getX() + dx, c.getZ() + dz, 9);
                int top = surf + 1 + (int) Math.round(dome * peak + (n - 0.5) * 2.0 * dome);
                boolean beach = d > 0.72;
                for (int y = surf - 5; y <= top; y++) {
                    Block b;
                    if (beach) b = y >= top - 1 ? Blocks.SAND : Blocks.SANDSTONE;
                    else if (y == top) b = Blocks.GRASS_BLOCK;
                    else if (y >= top - 2) b = Blocks.DIRT;
                    else b = Blocks.STONE;
                    out.put(new BlockPos(c.getX() + dx, y, c.getZ() + dz), b.getDefaultState());
                }
                if (!beach && top > surf + 1) {
                    BlockPos gt = new BlockPos(c.getX() + dx, top, c.getZ() + dz);
                    grassTops.add(gt);
                    grassAt.put(xzKey(gt.getX(), gt.getZ()), gt);
                }
            }
        }
        if (grassTops.isEmpty()) return true;

        // palmiers (bois de jungle penché + feuilles)
        int palms = bambooIsle ? 1 + rnd.nextInt(2) : 3 + rnd.nextInt(4);
        for (int i = 0; i < palms; i++) {
            BlockPos g = grassTops.get(rnd.nextInt(grassTops.size()));
            int h = 6 + rnd.nextInt(3);
            Direction lean = Direction.fromHorizontal(rnd.nextInt(4));
            BlockPos p = g.up();
            for (int y = 0; y < h; y++) {
                if (y > h - 3) p = p.offset(lean);       // le tronc se penche au sommet
                out.put(p, Blocks.JUNGLE_LOG.getDefaultState());
                p = p.up();
            }
            BlockPos crown = p.down();
            BlockState leaf = Blocks.JUNGLE_LEAVES.getDefaultState()
                    .with(Properties.PERSISTENT, true);
            out.put(crown.up(), leaf);
            for (Direction d : Direction.Type.HORIZONTAL) {
                out.put(crown.offset(d), leaf);
                out.put(crown.offset(d, 2), leaf);       // palmes étalées
                out.put(crown.offset(d, 2).down(), leaf);
            }
        }

        // bosquets de bambou (vrais blocs bamboo sur herbe)
        int groves = bambooIsle ? 5 + rnd.nextInt(4) : 1 + rnd.nextInt(2);
        for (int i = 0; i < groves; i++) {
            BlockPos g = grassTops.get(rnd.nextInt(grassTops.size()));
            int stalks = 5 + rnd.nextInt(7);
            for (int s = 0; s < stalks; s++) {
                int bx = g.getX() + rnd.nextInt(7) - 3, bz = g.getZ() + rnd.nextInt(7) - 3;
                // ancre chaque tige sur une colonne d'herbe connue (lookup O(1))
                BlockPos anchor = grassAt.get(xzKey(bx, bz));
                if (anchor == null) continue;
                int bh = 4 + rnd.nextInt(6);
                for (int y = 1; y <= bh; y++) {
                    out.put(anchor.up(y), Blocks.BAMBOO.getDefaultState());
                }
            }
        }

        // fleurs
        int flowers = 4 + rnd.nextInt(6);
        Block[] flora = {Blocks.DANDELION, Blocks.POPPY, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER};
        for (int i = 0; i < flowers; i++) {
            BlockPos g = grassTops.get(rnd.nextInt(grassTops.size()));
            if (!out.containsKey(g.up())) {
                out.put(g.up(), flora[rnd.nextInt(flora.length)].getDefaultState());
            }
        }

        // 1-2 coffres de butin « enterrés » (dans une fosse d'un bloc)
        int nChests = 1 + (rnd.nextFloat() < 0.4f ? 1 : 0);
        for (int i = 0; i < nChests && !grassTops.isEmpty(); i++) {
            BlockPos g = grassTops.get(rnd.nextInt(grassTops.size()));
            out.put(g, Blocks.CHEST.getDefaultState());   // remplace le bloc d'herbe → fosse
            chests.add(g);
        }
        return true;
    }

    // ══ 2. VILLAGES FLOTTANTS ═════════════════════════════════════════
    private static boolean planVillage(ServerWorld w, BlockPos c, Random rnd,
                                       Map<BlockPos, BlockState> out, List<BlockPos> chests) {
        int deck = c.getY() + 1;   // planches au ras de l'eau
        BlockPos probe = new BlockPos(c.getX(), deck, c.getZ());
        if (w.getBlockState(probe).isSolidBlock(w, probe)) return false;

        int n = 3 + rnd.nextInt(3);   // 3-5 pontons
        List<BlockPos> centers = new ArrayList<>();
        centers.add(new BlockPos(c.getX(), deck, c.getZ()));
        for (int i = 1; i < n; i++) {
            double a = (Math.PI * 2 / (n - 1)) * (i - 1) + rnd.nextDouble() * 0.5;
            int dist = 13 + rnd.nextInt(5);
            centers.add(new BlockPos(c.getX() + (int) (Math.cos(a) * dist), deck,
                    c.getZ() + (int) (Math.sin(a) * dist)));
        }

        BlockState plank = Blocks.SPRUCE_PLANKS.getDefaultState();
        BlockState fence = Blocks.SPRUCE_FENCE.getDefaultState();
        for (int i = 0; i < centers.size(); i++) {
            BlockPos p = centers.get(i);
            // ponton 7×7 sur barils flottants
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    out.put(p.add(dx, 0, dz), plank);
                }
            }
            for (int[] q : new int[][]{{-3, -3}, {-3, 3}, {3, -3}, {3, 3}}) {
                out.put(p.add(q[0], -1, q[1]), Blocks.BARREL.getDefaultState()
                        .with(Properties.FACING, Direction.DOWN));
                out.put(p.add(q[0], 1, q[1]), fence);
            }
            out.put(p.add(3, 2, 3), Blocks.LANTERN.getDefaultState());

            if (i == 0) {
                // ponton-marché : étals (barils + coffre marchand)
                out.put(p.add(-2, 1, 0), Blocks.BARREL.getDefaultState());
                out.put(p.add(-2, 1, 1), Blocks.BARREL.getDefaultState());
                out.put(p.add(-2, 2, 0), Blocks.SPRUCE_SLAB.getDefaultState());
                out.put(p.add(-2, 2, 1), Blocks.SPRUCE_SLAB.getDefaultState());
                BlockPos chest = p.add(2, 1, 0);
                out.put(chest, Blocks.CHEST.getDefaultState()
                        .with(Properties.HORIZONTAL_FACING, Direction.WEST));
                chests.add(chest);
                out.put(p.add(0, 1, -2), Blocks.HAY_BLOCK.getDefaultState());
            } else if (rnd.nextFloat() < 0.75f) {
                hut(out, p, rnd);
            }
        }

        // passerelles (chemin en L, planches + garde-corps épars)
        for (int i = 1; i < centers.size(); i++) {
            BlockPos a = centers.get(0), b = centers.get(i);
            int x = a.getX(), z = a.getZ();
            while (x != b.getX() || z != b.getZ()) {
                if (x != b.getX()) x += Integer.signum(b.getX() - x);
                else z += Integer.signum(b.getZ() - z);
                BlockPos pw = new BlockPos(x, deck, z);
                if (!out.containsKey(pw)) {
                    out.put(pw, plank);
                    if (rnd.nextFloat() < 0.18f) out.put(pw.up(), fence);
                    if (rnd.nextFloat() < 0.06f) {
                        out.put(pw.up(), fence);
                        out.put(pw.up(2), Blocks.LANTERN.getDefaultState());
                    }
                }
            }
        }
        return true;
    }

    /** cabane 5×5 : murs planches, porte, fenêtre, toit en escaliers. */
    private static void hut(Map<BlockPos, BlockState> out, BlockPos p, Random rnd) {
        BlockState wall = Blocks.SPRUCE_PLANKS.getDefaultState();
        Direction front = Direction.fromHorizontal(rnd.nextInt(4));
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                if (!edge) continue;
                for (int y = 1; y <= 3; y++) {
                    out.put(p.add(dx, y, dz), Math.abs(dx) == 2 && Math.abs(dz) == 2
                            ? Blocks.SPRUCE_LOG.getDefaultState() : wall);
                }
            }
        }
        // porte (face avant) + fenêtre (face opposée)
        BlockPos door = p.offset(front, 2).up();
        out.put(door, Blocks.SPRUCE_DOOR.getDefaultState()
                .with(Properties.HORIZONTAL_FACING, front.getOpposite())
                .with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        out.put(door.up(), Blocks.SPRUCE_DOOR.getDefaultState()
                .with(Properties.HORIZONTAL_FACING, front.getOpposite())
                .with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        out.put(p.offset(front.getOpposite(), 2).up(2), Blocks.GLASS_PANE.getDefaultState());
        // toit pyramidal en escaliers
        Direction ax = front.getAxis() == Direction.Axis.X ? Direction.NORTH : Direction.EAST;
        for (int ring = 2; ring >= 0; ring--) {
            int y = 4 + (2 - ring);
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    boolean edge = Math.abs(dx) == ring || Math.abs(dz) == ring;
                    if (ring > 0 && !edge) continue;
                    BlockState s;
                    if (ring == 0) s = Blocks.SPRUCE_SLAB.getDefaultState();
                    else {
                        Direction f = Math.abs(dx) == ring
                                ? (dx > 0 ? Direction.WEST : Direction.EAST)
                                : (dz > 0 ? Direction.NORTH : Direction.SOUTH);
                        s = Blocks.SPRUCE_STAIRS.getDefaultState()
                                .with(Properties.HORIZONTAL_FACING, f.getOpposite());
                    }
                    out.put(p.add(dx, y, dz), s);
                }
            }
        }
        out.put(p.up(), Blocks.SPRUCE_PLANKS.getDefaultState());   // seuil intérieur (déco)
    }

    private static void spawnMerchant(ServerWorld w, BlockPos c) {
        int y = Rafts.seaSurfaceY(w);
        // pas de doublon : un « Marchand » traîne déjà ?
        var box = new net.minecraft.util.math.Box(c.getX() - 6, y - 2, c.getZ() - 6,
                c.getX() + 6, y + 4, c.getZ() + 6);
        if (!w.getEntitiesByClass(ArmorStandEntity.class, box,
                e -> e.hasCustomName()).isEmpty()) return;
        ArmorStandEntity as = new ArmorStandEntity(w, c.getX() + 0.5, y, c.getZ() - 1.5);
        as.setCustomName(Text.literal("§6☺ Marchand"));
        as.setCustomNameVisible(true);
        as.setInvulnerable(true);
        as.setNoGravity(true);
        as.equipStack(net.minecraft.entity.EquipmentSlot.HEAD,
                new ItemStack(Items.PLAYER_HEAD));
        w.spawnEntity(as);
    }

    // ══ 3. RUINES ÉRODÉES ═════════════════════════════════════════════
    private static boolean planRuin(ServerWorld w, BlockPos c, Random rnd,
                                    Map<BlockPos, BlockState> out, List<BlockPos> chests) {
        int surf = c.getY();
        BlockPos probe = new BlockPos(c.getX(), surf + 1, c.getZ());
        // sonde large : une ruine met ses blocs autour, pas forcément au centre
        boolean built = false;
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos q = probe.offset(d, 4);
            if (w.getBlockState(q).isSolidBlock(w, q)) { built = true; break; }
        }
        if (built) return false;

        int shape = rnd.nextInt(3);
        switch (shape) {
            case 0 -> {   // cercle de colonnes
                int nCol = 5 + rnd.nextInt(4), rad = 4 + rnd.nextInt(4);
                for (int i = 0; i < nCol; i++) {
                    double a = Math.PI * 2 * i / nCol;
                    int x = c.getX() + (int) Math.round(Math.cos(a) * rad);
                    int z = c.getZ() + (int) Math.round(Math.sin(a) * rad);
                    column(out, rnd, x, z, surf - 8, surf + 2 + rnd.nextInt(5));
                }
                // arche : deux colonnes reliées par un linteau
                if (rnd.nextFloat() < 0.6f) {
                    int top = surf + 4;
                    for (int dx = -2; dx <= 2; dx++) {
                        out.put(new BlockPos(c.getX() + dx, top, c.getZ()),
                                erodedStone(rnd));
                    }
                }
            }
            case 1 -> {   // mur effondré
                int len = 8 + rnd.nextInt(5);
                Direction dir = Direction.fromHorizontal(rnd.nextInt(4));
                for (int i = 0; i < len; i++) {
                    int h = Math.max(1, 5 - Math.abs(i - len / 3) + rnd.nextInt(2) - 1);
                    BlockPos base = c.offset(dir, i - len / 2);
                    if (rnd.nextFloat() < 0.15f) continue;   // brèche
                    for (int y = surf - 8; y <= surf - 2 + h; y++) {
                        out.put(new BlockPos(base.getX(), y, base.getZ()), erodedStone(rnd));
                    }
                }
            }
            default -> {   // tour penchée
                int h = 9 + rnd.nextInt(4);
                Direction lean = Direction.fromHorizontal(rnd.nextInt(4));
                int ox = 0, oz = 0;
                for (int y = 0; y <= h; y++) {
                    if (y > 0 && y % 3 == 0) { ox += lean.getOffsetX(); oz += lean.getOffsetZ(); }
                    for (int dx = 0; dx <= 1; dx++) {
                        for (int dz = 0; dz <= 1; dz++) {
                            if (y > h - 3 && rnd.nextFloat() < 0.4f) continue;   // sommet rongé
                            out.put(new BlockPos(c.getX() + ox + dx, surf - 8 + y,
                                    c.getZ() + oz + dz), erodedStone(rnd));
                        }
                    }
                }
            }
        }
        // gravats au pied + parfois un coffre immergé
        for (int i = 0; i < 8; i++) {
            out.put(new BlockPos(c.getX() + rnd.nextInt(9) - 4, surf - 8 + rnd.nextInt(2),
                    c.getZ() + rnd.nextInt(9) - 4),
                    (rnd.nextBoolean() ? Blocks.GRAVEL : Blocks.MOSSY_COBBLESTONE).getDefaultState());
        }
        if (rnd.nextFloat() < 0.55f) {
            BlockPos chest = new BlockPos(c.getX(), surf - 7, c.getZ());
            out.put(chest, Blocks.CHEST.getDefaultState()
                    .with(Properties.WATERLOGGED, true));
            chests.add(chest);
        }
        return true;
    }

    private static void column(Map<BlockPos, BlockState> out, Random rnd,
                               int x, int z, int from, int to) {
        for (int y = from; y <= to; y++) {
            if (y > to - 2 && rnd.nextFloat() < 0.3f) continue;   // sommet ébréché
            out.put(new BlockPos(x, y, z), erodedStone(rnd));
        }
    }

    private static BlockState erodedStone(Random rnd) {
        float f = rnd.nextFloat();
        if (f < 0.30f) return Blocks.MOSSY_STONE_BRICKS.getDefaultState();
        if (f < 0.55f) return Blocks.CRACKED_STONE_BRICKS.getDefaultState();
        if (f < 0.75f) return Blocks.STONE_BRICKS.getDefaultState();
        if (f < 0.90f) return Blocks.COBBLED_DEEPSLATE.getDefaultState();
        return Blocks.DEEPSLATE_TILES.getDefaultState();
    }

    // ══ 4. GRANDES ÉPAVES ═════════════════════════════════════════════
    private static boolean planWreck(ServerWorld w, BlockPos origin, int surf, Random rnd,
                                     Map<BlockPos, BlockState> out, List<BlockPos> chests) {
        boolean floating = rnd.nextFloat() < 0.30f && surf != -9999;
        int y0;
        if (floating) {
            y0 = surf - 2;                                     // à moitié submergée
        } else {
            int floor = seaFloor(w, origin.getX(), origin.getZ());
            if (floor == -9999) return false;
            y0 = floor + 1;                                    // échouée sur le fond
        }
        BlockPos base = new BlockPos(origin.getX(), y0, origin.getZ());
        BlockPos probe = base.up();
        if (w.getBlockState(probe).isSolidBlock(w, probe)) return false;

        boolean alongX = rnd.nextBoolean();
        BlockState plank = Blocks.DARK_OAK_PLANKS.getDefaultState();
        BlockState log = Blocks.DARK_OAK_LOG.getDefaultState()
                .with(PillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        int half = 8;   // longueur ~17

        for (int i = -half; i <= half; i++) {
            // largeur incurvée : fine aux extrémités, large au milieu
            int width = (int) Math.round(3.2 * Math.cos((double) i / half * Math.PI / 2)) + 1;
            int hullH = 3 + (Math.abs(i) < 3 ? 1 : 0);
            BlockPos row = alongX ? base.add(i, 0, 0) : base.add(0, 0, i);
            // quille
            out.put(row, log);
            for (int j = -width; j <= width; j++) {
                BlockPos p = alongX ? row.add(0, 0, j) : row.add(j, 0, 0);
                boolean side = Math.abs(j) == width;
                for (int y = 1; y <= hullH; y++) {
                    if (side) {
                        if (rnd.nextFloat() < 0.85f) out.put(p.up(y), plank);   // flanc troué
                    } else if (y == 1) {
                        out.put(p.up(), plank);   // plancher de cale
                    } else if (y == hullH && Math.abs(i) > half - 4 && rnd.nextFloat() < 0.7f) {
                        out.put(p.up(y), plank);  // restes de pont (proue/poupe)
                    }
                }
            }
        }
        // proue relevée
        BlockPos bow = alongX ? base.add(half + 1, 2, 0) : base.add(0, 2, half + 1);
        out.put(bow, log);
        out.put(bow.up(), log);
        // mât cassé, penché
        Direction lean = alongX ? Direction.SOUTH : Direction.EAST;
        BlockPos mast = base.add(alongX ? -2 : 0, 4, alongX ? 0 : -2);
        for (int y = 0; y < 4; y++) {
            out.put(mast.up(y), Blocks.DARK_OAK_LOG.getDefaultState());
        }
        BlockPos broken = mast.up(4);
        for (int i = 1; i <= 3; i++) {
            out.put(broken.offset(lean, i).up(i / 2), Blocks.DARK_OAK_LOG.getDefaultState()
                    .with(PillarBlock.AXIS, lean.getAxis()));
        }
        // coffre dans la cale
        BlockPos chest = base.add(alongX ? 2 : 0, 2, alongX ? 0 : 2);
        out.put(chest, Blocks.CHEST.getDefaultState()
                .with(Properties.WATERLOGGED, !floating));
        chests.add(chest);
        return true;
    }

    // ── coffres : remplissage manuel déterministe ─────────────────────
    private static void fillChest(ServerWorld world, BlockPos p, int type, Random rnd) {
        if (!world.isChunkLoaded(p.getX() >> 4, p.getZ() >> 4)) return;
        if (!(world.getBlockEntity(p) instanceof ChestBlockEntity ch)) return;
        switch (type) {
            case T_ISLAND -> {   // survie : nourriture, fer, graines rares, carte
                ch.setStack(10, new ItemStack(Items.BREAD, 4 + rnd.nextInt(5)));
                ch.setStack(12, new ItemStack(Items.IRON_INGOT, 2 + rnd.nextInt(4)));
                ch.setStack(14, new ItemStack(Items.MELON_SEEDS, 2 + rnd.nextInt(3)));
                if (rnd.nextFloat() < 0.5f) ch.setStack(15, new ItemStack(Items.PUMPKIN_SEEDS, 2));
                if (rnd.nextFloat() < 0.4f) ch.setStack(16, new ItemStack(Items.GOLDEN_CARROT, 2));
                if (rnd.nextFloat() < 0.10f) ch.setStack(13,
                        new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1));
            }
            case T_VILLAGE -> {   // marchand : troc & vivres
                ch.setStack(10, new ItemStack(Items.EMERALD, 2 + rnd.nextInt(4)));
                ch.setStack(12, new ItemStack(Items.COOKED_COD, 3 + rnd.nextInt(4)));
                ch.setStack(14, new ItemStack(Items.SPRUCE_PLANKS, 8 + rnd.nextInt(9)));
                if (rnd.nextFloat() < 0.35f) ch.setStack(16, new ItemStack(Items.NAME_TAG, 1));
            }
            case T_RUIN -> {   // vestiges
                ch.setStack(11, new ItemStack(Items.LAPIS_LAZULI, 3 + rnd.nextInt(5)));
                ch.setStack(13, new ItemStack(Items.BONE, 2 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.30f) ch.setStack(15, new ItemStack(Items.EXPERIENCE_BOTTLE, 2));
                if (rnd.nextFloat() < 0.12f) ch.setStack(12,
                        new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1));
            }
            default -> {   // pirate
                ch.setStack(10, new ItemStack(Items.EMERALD, 4 + rnd.nextInt(7)));
                ch.setStack(12, new ItemStack(Items.GUNPOWDER, 4 + rnd.nextInt(6)));
                ch.setStack(14, new ItemStack(Items.GOLD_NUGGET, 5 + rnd.nextInt(8)));
                if (rnd.nextFloat() < 0.45f) ch.setStack(16,
                        new ItemStack(gg.echelon.harbor.HarborBlocks.RUM_BOTTLE, 2));
                if (rnd.nextFloat() < 0.15f) ch.setStack(11,
                        new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1));
            }
        }
    }

    // ── annonce de découverte (actionbar + son, 1re approche <40 blocs) ─
    private static final String[] DISCOVER_MSG = {
            "§6⚑ ÎLE SAUVAGE — un coffre y est enterré…",
            "§b⚑ VILLAGE FLOTTANT — quelqu'un vit encore ici.",
            "§7⚑ RUINES ANCIENNES émergent des flots…",
            "§8⚑ ÉPAVE — sa cale n'a pas été fouillée."
    };

    private static void tickDiscovery(net.minecraft.server.MinecraftServer srv) {
        ServerWorld w = srv.getWorld(Rafts.OCEAN);
        if (w == null || SITES.isEmpty()) return;
        for (ServerPlayerEntity pl : w.getPlayers()) {
            Set<Long> seen = SEEN.computeIfAbsent(pl.getUuid(), k -> new HashSet<>());
            for (Map.Entry<Long, Integer> e : SITES.entrySet()) {
                if (seen.contains(e.getKey())) continue;
                BlockPos s = BlockPos.fromLong(e.getKey());
                double dx = s.getX() - pl.getX(), dz = s.getZ() - pl.getZ();
                if (dx * dx + dz * dz > 40 * 40) continue;
                seen.add(e.getKey());
                pl.sendMessage(Text.literal(DISCOVER_MSG[e.getValue()]), true);
                w.playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                        SoundCategory.AMBIENT, 0.8f, 0.7f);
            }
        }
    }

    // ── value-noise léger (même famille que SeaFloorRelief) ───────────
    private static double noise(long seed, int x, int z, int cell) {
        int gx = Math.floorDiv(x, cell), gz = Math.floorDiv(z, cell);
        double fx = (x - gx * (double) cell) / cell, fz = (z - gz * (double) cell) / cell;
        double a = rand(seed, gx, gz), b = rand(seed, gx + 1, gz);
        double c = rand(seed, gx, gz + 1), d = rand(seed, gx + 1, gz + 1);
        double ux = fx * fx * (3 - 2 * fx), uz = fz * fz * (3 - 2 * fz);
        return a + (b - a) * ux + (c - a) * uz + (a - b - c + d) * ux * uz;
    }

    private static double rand(long seed, int gx, int gz) {
        long h = seed ^ (gx * 341873128712L) ^ (gz * 132897987541L);
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        h = (h ^ (h >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return ((h >>> 11) & 0xFFFFFF) / (double) 0xFFFFFF;
    }
}
