package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

/**
 * ÎLES ET VILLAGES FLOTTANTS DES MONDES-RADEAU ({@code harbor:raft/<uuid>}).
 *
 * <p>Trois familles de contenu, révélées progressivement par la bordure de
 * monde qui s'agrandit ({@code Rafts.applyBorder} : 50×50 au départ, +4
 * blocs/heure, cap 2000) :
 * <ul>
 *   <li><b>Petites îles rocheuses</b> (Ø 8-16) dès ~40 blocs du raft ;</li>
 *   <li><b>Grandes îles forestières</b> (≤ 40×40) à 100+ blocs, dont UNE
 *       GARANTIE à ~112 blocs du raft (l'« île de départ ») ;</li>
 *   <li><b>Villages de pêcheurs sur pilotis</b> (rares) à 300+ blocs,
 *       espacés d'au moins ~400 blocs entre eux.</li>
 * </ul>
 *
 * <p>Même architecture que {@link Islands} (océan partagé) : placement 100 %
 * déterministe par grille de cellules hachée avec la seed du monde (un chunk
 * « élu » par cellule), déclenchement au chargement de ce chunk, et pose
 * BUDGÉTÉE par tick (flags {@code 2|16}, jamais de carve synchrone).
 * Idempotent : la sonde {@code y=384} (premier Y d'air du superflat) détecte
 * un site déjà bâti et évite tout doublon (villageois compris).
 */
public final class RaftIslands {

    // ── grilles déterministes (tailles en CHUNKS) ──────────────────────
    /** petites îles : cellule 4×4 chunks (64 b) — premières à ~40-80 b du raft. */
    private static final int SMALL_CELL = 4;
    /** grandes îles : cellule 12×12 chunks (192 b), chunk élu au centre de la
     *  cellule → deux grandes îles ne peuvent jamais être à moins de ~128 b. */
    private static final int LARGE_CELL = 12;
    /** villages : cellule 32×32 chunks (512 b), élu dans le tiers central
     *  → espacement garanti ≥ ~400 b entre deux villages. */
    private static final int VILLAGE_CELL = 32;
    /** pâturages flottants : cellule 7×7 chunks (112 b) à 30 % → nettement
     *  plus rares que les petites îles rocheuses (4×4 à 60 %). */
    private static final int PASTURE_CELL = 7;

    private static final float SMALL_CHANCE = 0.60f;
    private static final float LARGE_CHANCE = 0.75f;
    private static final float VILLAGE_CHANCE = 0.60f;
    private static final float PASTURE_CHANCE = 0.30f;

    /** distances minimales au centre du monde (= raft du joueur, ~0,0).
     *  LARGE : 100 (et non 150) — la bordure démarre à 50×50 et grandit de
     *  4 blocs/h : à 150+, la première grande île restait hors de vue et hors
     *  d'atteinte pendant des dizaines d'heures. */
    private static final int SMALL_MIN_DIST = 40;
    private static final int LARGE_MIN_DIST = 100;
    private static final int VILLAGE_MIN_DIST = 300;
    private static final int PASTURE_MIN_DIST = 56;

    /** ÎLE DE DÉPART GARANTIE : une grande île forestière à ~{@value} blocs du
     *  raft (7 chunks : dans la view-distance dès la première connexion, donc
     *  chunk chargé et île VISIBLE depuis le raft), direction dérivée de l'id
     *  du monde (stable, varie d'un joueur à l'autre). Indépendante de la
     *  probabilité 75 % de la grille : elle existe TOUJOURS. */
    private static final int STARTER_DIST = 112;

    /** premier Y d'AIR du superflat radeau (eau 344..383) — sert de sonde
     *  « déjà construit » : après pose, la colonne centrale y est solide. */
    private static final int FIRST_AIR_Y = Rafts.OCEAN_SURFACE_Y;   // 384
    /** fond plat solide du superflat (dernier bloc solide = 343). */
    private static final int FLOOR_Y = 344;

    private enum Kind { SMALL, LARGE, VILLAGE, PASTURE }

    private record Pending(ServerWorld world, BlockPos center, Kind kind) {}

    /** chantier en cours, posé par tranches de {@link #BLOCKS_PER_TICK}. */
    private static final class Build {
        ServerWorld world;
        List<Map.Entry<BlockPos, BlockState>> blocks;
        int idx = 0;
        BlockPos chest;
        BlockPos villagerAt;   // non-null → village : PNJ à spawner à la fin
        BlockPos animalsAt;    // non-null → pâturage : bêtes à spawner à la fin
        long seed;
        Kind kind;
    }

    private static final Queue<Pending> QUEUE = new ArrayDeque<>();
    private static final List<Build> BUILDING = new ArrayList<>();
    private static final int QUEUE_CAP = 96;
    private static final int BLOCKS_PER_TICK = 384;
    private static final int MAX_BUILDING = 3;

    /** sites déjà mis en file cette session (anti-doublon entre le déclencheur
     *  CHUNK_LOAD et le scan périodique). Clé : {@code dim|kind|x|z}. */
    private static final java.util.Set<String> QUEUED = new java.util.HashSet<>();

    private RaftIslands() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!isRaftWorld(world)) return;
            ChunkPos cp = chunk.getPos();
            long seed = world.getSeed();
            // priorité au plus rare : village > grande île > pâturage > petite île
            if (tryClaim(world, cp, seed, Kind.VILLAGE)) return;
            if (tryClaim(world, cp, seed, Kind.LARGE)) return;
            if (tryClaim(world, cp, seed, Kind.PASTURE)) return;
            tryClaim(world, cp, seed, Kind.SMALL);
        });
        Perf.tick("iles-raft", srv -> {
            if (!QUEUE.isEmpty() && BUILDING.size() < MAX_BUILDING) {
                Pending p = QUEUE.poll();
                // MONDE DÉCHARGÉ : un Pending garde l'INSTANCE du monde. Si le
                // monde-radeau a été déchargé (déconnexion), l'entrée ne serait
                // plus jamais constructible : re-poussée en boucle à chaque tick,
                // elle retenait l'ancien ServerWorld (fuite), bouchait la file
                // jusqu'à QUEUE_CAP et, la clé restant dans QUEUED, le site ne se
                // reconstruisait JAMAIS au retour du joueur (nouvelle instance).
                if (srv.getWorld(p.world.getRegistryKey()) != p.world) {
                    QUEUED.remove(queueKey(p.world, p.kind, p.center));   // re-éligible à la re-connexion
                } else if (!NearPlayer.within(p.world, p.center.getX(), p.center.getZ(), 224)) {
                    // aucun joueur à portée : on garde le site en file au lieu de
                    // le PERDRE (l'ancien code le jetait — l'île ne réapparaissait
                    // qu'au prochain rechargement du chunk élu, c'est-à-dire jamais
                    // tant que le joueur restait dans sa bordure).
                    if (QUEUE.size() < QUEUE_CAP) QUEUE.add(p);
                } else if (!p.world.isChunkLoaded(p.center.getX() >> 4, p.center.getZ() >> 4)) {
                    QUEUED.remove(queueKey(p.world, p.kind, p.center));   // redeviendra éligible
                } else {
                    build(p.world, p.center, p.kind);
                }
            }
            tickBuild();
            // FILET DE SÉCURITÉ (toutes les 5 s) : CHUNK_LOAD ne suffit pas —
            // un chunk élu peut avoir été chargé avant l'init du mod, ou son
            // événement consommé alors que la file était pleine. On re-teste
            // les cellules autour de chaque joueur des mondes radeau, plus
            // l'île de départ garantie.
            if (srv.getTicks() % 100 == 0) scanNearPlayers(srv);
        });
    }

    /** rebalaye les cellules à portée (224 b) de chaque joueur des mondes radeau
     *  et met en file tout site élu dont le chunk est déjà chargé. */
    private static void scanNearPlayers(net.minecraft.server.MinecraftServer srv) {
        for (ServerWorld w : srv.getWorlds()) {
            if (!isRaftWorld(w) || w.getPlayers().isEmpty()) continue;
            long seed = w.getSeed();
            maybeQueue(w, starterChunk(w), Kind.LARGE, true);   // île de départ garantie
            for (var pl : w.getPlayers()) {
                int px = (int) pl.getX(), pz = (int) pl.getZ();
                for (Kind kind : Kind.values()) {
                    int cellB = switch (kind) { case SMALL -> SMALL_CELL; case LARGE -> LARGE_CELL; case PASTURE -> PASTURE_CELL; default -> VILLAGE_CELL; } * 16;
                    int c0x = Math.floorDiv(px - 224, cellB), c1x = Math.floorDiv(px + 224, cellB);
                    int c0z = Math.floorDiv(pz - 224, cellB), c1z = Math.floorDiv(pz + 224, cellB);
                    for (int cx = c0x; cx <= c1x; cx++) {
                        for (int cz = c0z; cz <= c1z; cz++) {
                            ChunkPos elect = chosen(seed, cx, cz, kind);
                            if (elect != null) maybeQueue(w, elect, kind, false);
                        }
                    }
                }
            }
        }
    }

    /** chunk de l'île de départ garantie du monde donné (déterministe). */
    private static ChunkPos starterChunk(ServerWorld w) {
        long h = (w.getRegistryKey().getValue().hashCode() * 0x9E3779B97F4A7C15L) ^ w.getSeed();
        double ang = ((h >>> 8) & 0xFFFF) / 65536.0 * Math.PI * 2;
        int x = (int) Math.round(Math.cos(ang) * STARTER_DIST);
        int z = (int) Math.round(Math.sin(ang) * STARTER_DIST);
        return new ChunkPos(x >> 4, z >> 4);
    }

    /** centre-bloc de l'île de départ garantie. */
    private static BlockPos starterCenter(ServerWorld w) {
        ChunkPos c = starterChunk(w);
        return new BlockPos(c.getStartX() + 8, 0, c.getStartZ() + 8);
    }

    private static String queueKey(ServerWorld w, Kind kind, BlockPos center) {
        return w.getRegistryKey().getValue() + "|" + kind + "|" + center.getX() + "|" + center.getZ();
    }

    /**
     * Met le site élu en file s'il est éligible (distance minimale, pas de
     * chevauchement, chunk chargé, pas déjà en file). {@code starter} = île de
     * départ garantie : ni distance minimale ni probabilité, elle existe toujours.
     *
     * @return vrai si le site est ÉLIGIBLE (même s'il était déjà en file).
     */
    private static boolean maybeQueue(ServerWorld world, ChunkPos elect, Kind kind, boolean starter) {
        BlockPos center = new BlockPos(elect.getStartX() + 8, 0, elect.getStartZ() + 8);
        long seed = world.getSeed();
        if (!starter) {
            int minDist = switch (kind) { case SMALL -> SMALL_MIN_DIST; case LARGE -> LARGE_MIN_DIST; case PASTURE -> PASTURE_MIN_DIST; default -> VILLAGE_MIN_DIST; };
            if (Math.hypot(center.getX(), center.getZ()) < minDist) return false;
            // pas de chevauchement : petite île hors des grandes/villages/île de
            // départ, grande île de grille hors des villages et de l'île de départ
            BlockPos st = starterCenter(world);
            double distStarter = Math.hypot(st.getX() - center.getX(), st.getZ() - center.getZ());
            if (kind == Kind.SMALL && (near(seed, center, Kind.LARGE, 44)
                    || near(seed, center, Kind.VILLAGE, 44) || distStarter < 44)) return false;
            if (kind == Kind.LARGE && (near(seed, center, Kind.VILLAGE, 56) || distStarter < 56)) return false;
            // pâturage : à l'écart de tout le reste (petit, il s'efface devant les autres)
            if (kind == Kind.PASTURE && (near(seed, center, Kind.SMALL, 24)
                    || near(seed, center, Kind.LARGE, 44)
                    || near(seed, center, Kind.VILLAGE, 44) || distStarter < 44)) return false;
        }
        if (!world.isChunkLoaded(elect.x, elect.z)) return true;   // éligible, mais pas déclenchable encore
        String key = queueKey(world, kind, center);
        if (QUEUED.contains(key)) return true;
        if (QUEUE.size() < QUEUE_CAP) {
            QUEUED.add(key);
            QUEUE.add(new Pending(world, center, kind));
        }
        return true;
    }

    /** vrai pour un monde-radeau privé {@code harbor:raft/<uuid>}. */
    private static boolean isRaftWorld(ServerWorld w) {
        Identifier id = w.getRegistryKey().getValue();
        return id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/");
    }

    // ── élection déterministe du chunk porteur, par grille ─────────────
    /** chunk élu de la cellule contenant (cellX,cellZ), ou null si cellule vide. */
    private static ChunkPos chosen(long worldSeed, int cellX, int cellZ, Kind kind) {
        int cell = switch (kind) { case SMALL -> SMALL_CELL; case LARGE -> LARGE_CELL; case PASTURE -> PASTURE_CELL; default -> VILLAGE_CELL; };
        float chance = switch (kind) { case SMALL -> SMALL_CHANCE; case LARGE -> LARGE_CHANCE; case PASTURE -> PASTURE_CHANCE; default -> VILLAGE_CHANCE; };
        long salt = switch (kind) { case SMALL -> 0x51AA11L; case LARGE -> 0xB16B00L; case PASTURE -> 0x9A57F0L; default -> 0xF15CE2L; };
        // marge intérieure : garantit l'espacement inter-cellules (villages ≥ ~400 b)
        int margin = switch (kind) { case SMALL -> 1; case LARGE -> 4; case PASTURE -> 1; default -> 13; };
        long seed = worldSeed ^ salt ^ (cellX * 341873128712L + cellZ * 132897987541L);
        Random rnd = Random.create(seed);
        if (rnd.nextFloat() > chance) return null;
        int span = cell - 2 * margin;
        return new ChunkPos(cellX * cell + margin + rnd.nextInt(span),
                            cellZ * cell + margin + rnd.nextInt(span));
    }

    /** centre-bloc du site élu de la cellule contenant le chunk (cx,cz), ou null. */
    private static BlockPos siteNear(long worldSeed, int chunkX, int chunkZ, Kind kind) {
        int cell = switch (kind) { case SMALL -> SMALL_CELL; case LARGE -> LARGE_CELL; case PASTURE -> PASTURE_CELL; default -> VILLAGE_CELL; };
        ChunkPos c = chosen(worldSeed, Math.floorDiv(chunkX, cell), Math.floorDiv(chunkZ, cell), kind);
        return c == null ? null : new BlockPos(c.getStartX() + 8, 0, c.getStartZ() + 8);
    }

    /** si (cp) est le chunk élu de sa cellule pour {@code kind}, met le site en file. */
    private static boolean tryClaim(ServerWorld world, ChunkPos cp, long seed, Kind kind) {
        int cell = switch (kind) { case SMALL -> SMALL_CELL; case LARGE -> LARGE_CELL; case PASTURE -> PASTURE_CELL; default -> VILLAGE_CELL; };
        ChunkPos elect = chosen(seed, Math.floorDiv(cp.x, cell), Math.floorDiv(cp.z, cell), kind);
        if (elect == null || elect.x != cp.x || elect.z != cp.z) return false;
        return maybeQueue(world, elect, kind, false);
    }

    /** un site {@code kind} élu existe-t-il à moins de {@code dist} blocs de p ? */
    private static boolean near(long seed, BlockPos p, Kind kind, int dist) {
        int cell = switch (kind) { case SMALL -> SMALL_CELL; case LARGE -> LARGE_CELL; case PASTURE -> PASTURE_CELL; default -> VILLAGE_CELL; } * 16;
        int cx = Math.floorDiv(p.getX(), cell), cz = Math.floorDiv(p.getZ(), cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                ChunkPos c = chosen(seed, cx + dx, cz + dz, kind);
                if (c == null) continue;
                if (Math.hypot(c.getStartX() + 8 - p.getX(), c.getStartZ() + 8 - p.getZ()) < dist) return true;
            }
        }
        return false;
    }

    // ── construction budgétée (même mécanique qu'Islands.tickBuild) ────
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
                if (b.chest != null) fillChest(b.world, b.chest, Random.create(b.seed), b.kind);
                if (b.villagerAt != null) spawnVillagers(b.world, b.villagerAt, Random.create(b.seed ^ 0x7E0FL));
                if (b.animalsAt != null) spawnPastureAnimals(b.world, b.animalsAt, Random.create(b.seed ^ 0xA21AL));
                BUILDING.remove(0);
            }
        }
    }

    private static void build(ServerWorld world, BlockPos c, Kind kind) {
        if (!world.isChunkLoaded(c.getX() >> 4, c.getZ() >> 4)) return;   // re-tentera au prochain chargement
        // sonde « déjà construit » : après pose, la colonne centrale est solide à 384
        BlockPos probe = new BlockPos(c.getX(), FIRST_AIR_Y, c.getZ());
        if (!world.getBlockState(probe).isAir()) return;
        int surf = waterSurface(world, c.getX(), c.getZ());
        if (surf == -9999) return;
        Random rnd = Random.create(world.getSeed() ^ c.asLong() ^ 0xAF7L);
        BlockPos[] chest = new BlockPos[1];
        BlockPos[] villager = new BlockPos[1];
        @SuppressWarnings("unchecked")
        Map<BlockPos, BlockState>[] box = new Map[1];
        BlockPos[] animals = new BlockPos[1];
        Perf.time("iles-raft-plan", () -> box[0] = switch (kind) {
            case SMALL -> smallPlan(world, c, surf, rnd, chest);
            case LARGE -> largePlan(world, c, surf, rnd, chest);
            case PASTURE -> pasturePlan(world, c, surf, rnd, animals);
            default -> villagePlan(c, surf, rnd, chest, villager);
        });
        Build b = new Build();
        b.world = world;
        b.blocks = new ArrayList<>(box[0].entrySet());
        b.chest = chest[0];
        b.villagerAt = villager[0];
        b.animalsAt = animals[0];
        b.seed = c.asLong();
        b.kind = kind;
        BUILDING.add(b);
    }

    /** Y du dernier bloc d'eau (383 sur superflat radeau vierge). */
    private static int waterSurface(ServerWorld world, int x, int z) {
        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
        for (int y = top + 1; y >= world.getBottomY(); y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (world.getFluidState(p).isIn(FluidTags.WATER)) return y;
            if (world.getBlockState(p).isSolidBlock(world, p)) return -9999;
        }
        return -9999;
    }

    // ── PETITE ÎLE ROCHEUSE (Ø 8-16) ───────────────────────────────────
    /**
     * Sable + herbe, un affleurement de pierre/andésite avec 1-3 minerais
     * exposés (charbon/fer), parfois un palmier improvisé ou de l'herbe haute.
     * Le socle descend en cône jusqu'au fond plat (344) : l'île est POSÉE.
     */
    private static Map<BlockPos, BlockState> smallPlan(ServerWorld world, BlockPos c, int surf,
                                                       Random rnd, BlockPos[] chestOut) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        int R = 4 + rnd.nextInt(5);              // rayon 4-8 → diamètre 8-16
        int peak = 2 + rnd.nextInt(2);
        long ns = world.getSeed() ^ c.asLong() ^ 0x5A11L;
        List<BlockPos> grassTops = new ArrayList<>();
        List<BlockPos> stoneTops = new ArrayList<>();

        for (int dx = -R - 2; dx <= R + 2; dx++) {
            for (int dz = -R - 2; dz <= R + 2; dz++) {
                int x = c.getX() + dx, z = c.getZ() + dz;
                double edge = R * (0.72 + 0.5 * noise(ns, x, z, 5));
                double dist = Math.hypot(dx, dz);
                if (dist > edge) continue;
                double n = dist / edge;
                double dome = Math.cos(n * Math.PI / 2);
                // ÉMERSION FRANCHE : la surface d'eau vanilla est à surf+1 (384) et
                // la nappe VISUELLE du client (houle GPU, SeaLift) monte de ~0,4 à
                // 1,5 bloc au-dessus. Plage à surf+2 (385, face sup. 386) : toujours
                // au sec ; intérieur à surf+3 et plus — l'île SORT de l'eau.
                int top = surf + 2 + (int) Math.round(dome * peak);
                boolean beach = n > 0.68;
                if (beach) top = Math.min(top, surf + 2);
                boolean rocky = !beach && noise(ns ^ 0x0CCL, x, z, 4) > 0.62;

                pillar(out, x, z, surf, top, n,
                        rocky ? Blocks.STONE : (beach ? Blocks.SAND : Blocks.GRASS_BLOCK),
                        rocky ? Blocks.ANDESITE : (beach ? Blocks.SAND : Blocks.DIRT),
                        Blocks.STONE);
                if (!beach && top > surf + 2) {
                    (rocky ? stoneTops : grassTops).add(new BlockPos(x, top, z));
                }
            }
        }
        // 1-3 minerais EXPOSÉS sur l'affleurement (un petit peu, pas une carrière)
        int ores = stoneTops.isEmpty() ? 0 : 1 + rnd.nextInt(3);
        for (int i = 0; i < ores && !stoneTops.isEmpty(); i++) {
            BlockPos g = pick(stoneTops, rnd);
            out.put(g, (rnd.nextFloat() < 0.6f ? Blocks.COAL_ORE : Blocks.IRON_ORE).getDefaultState());
        }
        // un peu de vie : palmier improvisé (40 %) + herbes hautes
        if (!grassTops.isEmpty()) {
            if (rnd.nextFloat() < 0.4f) smallPalm(out, rnd, pick(grassTops, rnd));
            scatter(out, rnd, grassTops, new Block[]{Blocks.SHORT_GRASS, Blocks.FERN}, 0.20f);
        }
        return out;   // pas de coffre sur les petites îles
    }

    /** palmier improvisé : rondins de chêne + croix de feuilles persistantes. */
    private static void smallPalm(Map<BlockPos, BlockState> out, Random rnd, BlockPos g) {
        int h = 4 + rnd.nextInt(2);
        for (int y = 1; y <= h; y++) out.put(g.up(y), Blocks.OAK_LOG.getDefaultState());
        BlockState leaf = Blocks.OAK_LEAVES.getDefaultState().with(Properties.PERSISTENT, true);
        BlockPos crown = g.up(h);
        out.putIfAbsent(crown.up(), leaf);
        for (Direction d : Direction.Type.HORIZONTAL) {
            out.putIfAbsent(crown.offset(d), leaf);
            out.putIfAbsent(crown.offset(d, 2).down(), leaf);
        }
    }

    // ── PÂTURAGE FLOTTANT (7×7 à 11×11) ────────────────────────────────
    /**
     * Petit pré suspendu sur pilotis : herbe à 385 (au sec, comme les plages),
     * forme organique, clôture de chêne PARTIELLE (~85 % du pourtour), une
     * botte de foin, des herbes hautes — et 2-4 bêtes persistantes (vaches,
     * cochons, et les SEULS moutons du jeu) posées à la fin du chantier.
     */
    private static Map<BlockPos, BlockState> pasturePlan(ServerWorld world, BlockPos c, int surf,
                                                         Random rnd, BlockPos[] animalsOut) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        int R = 3 + rnd.nextInt(3);              // rayon 3-5 → 7×7 à 11×11
        int top = surf + 2;                      // herbe à 385 : toujours au sec
        long ns = world.getSeed() ^ c.asLong() ^ 0x9A57F0L;
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState();
        BlockState fence = Blocks.OAK_FENCE.getDefaultState();

        int size = 2 * R + 3;
        boolean[][] mask = new boolean[size][size];
        for (int dx = -R - 1; dx <= R + 1; dx++) {
            for (int dz = -R - 1; dz <= R + 1; dz++) {
                int x = c.getX() + dx, z = c.getZ() + dz;
                double edge = R * (0.80 + 0.4 * noise(ns, x, z, 4));
                if (Math.hypot(dx, dz) > edge) continue;
                mask[dx + R + 1][dz + R + 1] = true;
                out.put(new BlockPos(x, top, z), Blocks.GRASS_BLOCK.getDefaultState());
                out.put(new BlockPos(x, top - 1, z), Blocks.DIRT.getDefaultState());
                out.put(new BlockPos(x, top - 2, z), Blocks.DIRT.getDefaultState());
            }
        }
        // le centre est TOUJOURS plein (sonde d'idempotence de build() à 384)
        out.put(new BlockPos(c.getX(), top, c.getZ()), Blocks.GRASS_BLOCK.getDefaultState());
        out.put(new BlockPos(c.getX(), top - 1, c.getZ()), Blocks.DIRT.getDefaultState());
        out.put(new BlockPos(c.getX(), top - 2, c.getZ()), Blocks.DIRT.getDefaultState());

        // pilotis + clôture partielle sur le pourtour
        for (int dx = -R - 1; dx <= R + 1; dx++) {
            for (int dz = -R - 1; dz <= R + 1; dz++) {
                int mx = dx + R + 1, mz = dz + R + 1;
                if (!mask[mx][mz]) continue;
                boolean rim = mx == 0 || mz == 0 || mx == size - 1 || mz == size - 1
                        || !mask[mx - 1][mz] || !mask[mx + 1][mz]
                        || !mask[mx][mz - 1] || !mask[mx][mz + 1];
                int x = c.getX() + dx, z = c.getZ() + dz;
                if (rim) {
                    // clôture PARTIELLE : ~85 % du pourtour (déterministe)
                    if (nrand(ns ^ 0xFE9CEL, x, z) < 0.85) {
                        out.put(new BlockPos(x, top + 1, z), fence);
                    }
                    // pilotis d'angle tous les ~3 blocs, plantés dans l'eau
                    if ((x + z) % 3 == 0) {
                        for (int y = surf - 5; y < top - 2; y++) {
                            out.putIfAbsent(new BlockPos(x, y, z), log);
                        }
                    }
                }
            }
        }
        // vie du pré : botte de foin + herbes hautes clairsemées (dans l'enclos)
        List<BlockPos> inner = new ArrayList<>();
        for (int dx = -R + 1; dx <= R - 1; dx++) {
            for (int dz = -R + 1; dz <= R - 1; dz++) {
                if (mask[dx + R + 1][dz + R + 1]) inner.add(new BlockPos(c.getX() + dx, top, c.getZ() + dz));
            }
        }
        if (!inner.isEmpty()) {
            out.put(pick(inner, rnd).up(), Blocks.HAY_BLOCK.getDefaultState());
            scatter(out, rnd, inner, new Block[]{Blocks.SHORT_GRASS, Blocks.SHORT_GRASS, Blocks.DANDELION}, 0.18f);
        }
        animalsOut[0] = new BlockPos(c.getX(), top + 1, c.getZ());
        return out;
    }

    /** 2-4 bêtes persistantes (40 % vache, 40 % cochon, 20 % mouton — les seuls
     *  moutons du jeu). Tag maison {@code hp_x_y_z} : PastureFlock les remonte
     *  sur la plateforme si elles tombent à l'eau. Idempotent (box sondée). */
    private static void spawnPastureAnimals(ServerWorld w, BlockPos at, Random rnd) {
        Box box = Box.of(at.toCenterPos(), 24, 12, 24);
        if (!w.getEntitiesByClass(net.minecraft.entity.passive.AnimalEntity.class, box,
                e -> e.getCommandTags().contains("harbor_pasture")).isEmpty()) return;
        int n = 2 + rnd.nextInt(3);
        for (int i = 0; i < n; i++) {
            float roll = rnd.nextFloat();
            EntityType<?> t = roll < 0.40f ? EntityType.COW : roll < 0.80f ? EntityType.PIG : EntityType.SHEEP;
            var e = t.create(w);
            if (!(e instanceof net.minecraft.entity.passive.AnimalEntity a)) continue;
            a.refreshPositionAndAngles(at.getX() + 0.5 + rnd.nextInt(3) - 1, at.getY(),
                    at.getZ() + 0.5 + rnd.nextInt(3) - 1, rnd.nextFloat() * 360f, 0);
            a.setPersistent();
            a.addCommandTag("harbor_pasture");
            a.addCommandTag("hp_" + at.getX() + "_" + at.getY() + "_" + at.getZ());
            w.spawnEntity(a);
        }
    }

    // ── GRANDE ÎLE FORESTIÈRE (≤ 40×40) ────────────────────────────────
    /**
     * Herbe + monticule doux, plage de sable en bordure, forêt vanilla
     * (chênes/bouleaux en gabarits), fleurs et hautes herbes, coffre discret.
     */
    private static Map<BlockPos, BlockState> largePlan(ServerWorld world, BlockPos c, int surf,
                                                       Random rnd, BlockPos[] chestOut) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        int R = 14 + rnd.nextInt(4);             // rayon 14-17 (+ bruit, borné à 20)
        int peak = 5 + rnd.nextInt(3);           // monticule central, pas de falaise
        long ns = world.getSeed() ^ c.asLong() ^ 0x1A26EL;
        List<BlockPos> grassTops = new ArrayList<>();

        for (int dx = -20; dx <= 20; dx++) {     // empreinte stricte ≤ 40×40
            for (int dz = -20; dz <= 20; dz++) {
                int x = c.getX() + dx, z = c.getZ() + dz;
                double edge = Math.min(20.0, R * (0.75 + 0.42 * noise(ns, x, z, 9)));
                double dist = Math.hypot(dx, dz);
                if (dist > edge) continue;
                double n = dist / edge;
                double dome = Math.cos(n * Math.PI / 2);
                double bump = (noise(ns ^ 0x9E37L, x, z, 6) - 0.5) * 1.6;
                // même émersion que smallPlan : plage à surf+2 (385), intérieur
                // surf+3..surf+9 — la nappe visuelle (≤ ~385,5) ne recouvre rien.
                int top = surf + 2 + (int) Math.round(dome * peak + bump * dome);
                boolean beach = n > 0.76;
                if (beach) top = Math.min(top, surf + 2);

                pillar(out, x, z, surf, top, n,
                        beach ? Blocks.SAND : Blocks.GRASS_BLOCK,
                        beach ? Blocks.SAND : Blocks.DIRT,
                        Blocks.STONE);
                if (!beach && top > surf + 2) grassTops.add(new BlockPos(x, top, z));
            }
        }
        // forêt vanilla : chênes et bouleaux, sous-bois de fleurs et d'herbes
        int trees = 6 + rnd.nextInt(5);
        for (int i = 0; i < trees && !grassTops.isEmpty(); i++) {
            BlockPos g = pick(grassTops, rnd);
            boolean birch = rnd.nextFloat() < 0.35f;
            canopyTree(out, g, birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG,
                    birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES,
                    4 + rnd.nextInt(3), 2 + rnd.nextInt(2));
        }
        scatter(out, rnd, grassTops, new Block[]{Blocks.SHORT_GRASS, Blocks.FERN, Blocks.SHORT_GRASS}, 0.22f);
        scatter(out, rnd, grassTops, FLOWERS, 0.07f);
        // coffre discret au sommet
        if (!grassTops.isEmpty()) {
            BlockPos g = pick(grassTops, rnd);
            BlockPos chest = g.up();
            out.put(chest, Blocks.CHEST.getDefaultState());
            chestOut[0] = chest;
        }
        return out;
    }

    /**
     * colonne de terrain : émergé plein depuis {@code surf-4}, puis socle en
     * CÔNE jusqu'au fond plat (344) — l'île repose sur le fond sans remplir
     * tout le cylindre (économie de blocs, silhouette naturelle en plongée).
     */
    private static void pillar(Map<BlockPos, BlockState> out, int x, int z, int surf, int top,
                               double n, Block topB, Block subB, Block deepB) {
        // partie « posée » : sous surf-4, la colonne n'existe que vers le centre
        double taper = 1.0 - n;                     // 1 au centre → 0 au bord
        int base = taper > 0.45 ? FLOOR_Y : surf - 4 - (int) (taper * 14);
        base = Math.max(FLOOR_Y, base);
        for (int y = base; y <= top; y++) {
            Block b;
            if (y == top) b = topB;
            else if (y >= top - 2) b = subB;
            else b = deepB;
            out.put(new BlockPos(x, y, z), b.getDefaultState());
        }
    }

    // ── VILLAGE DE PÊCHEURS SUR PILOTIS ────────────────────────────────
    /**
     * Plateforme centrale 9×9 en planches de sapin sur pilotis (rondins
     * plantés dans l'eau), 2-4 cabanes 5×5 reliées par des passerelles,
     * toits en escaliers, lanternes sur piquets, tonneaux, ponton
     * d'accostage 2×8 et coffre de butin modeste. 1-2 villageois.
     */
    private static Map<BlockPos, BlockState> villagePlan(BlockPos c, int surf, Random rnd,
                                                         BlockPos[] chestOut, BlockPos[] villagerOut) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        int deck = surf + 2;                     // planches à 385 : 1 bloc d'air au-dessus de l'eau
        BlockState plank = Blocks.SPRUCE_PLANKS.getDefaultState();
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState();
        BlockState fence = Blocks.SPRUCE_FENCE.getDefaultState();

        // plateforme centrale 9×9 + pilotis (le pilier CENTRAL monte jusqu'à 384 :
        // c'est la sonde d'idempotence de build()).
        platform(out, c.getX() - 4, c.getZ() - 4, 9, 9, deck, surf, plank, log);
        for (int y = surf - 6; y < deck; y++) out.put(new BlockPos(c.getX(), y, c.getZ()), log);

        // 2-4 cabanes autour de la place, chacune sur sa plateforme 7×7
        int huts = 2 + rnd.nextInt(3);
        Direction[] dirs = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        int skip = rnd.nextInt(4);               // direction laissée libre pour le ponton
        int placed = 0;
        Direction dockDir = dirs[skip];
        for (int i = 0; i < 4 && placed < huts; i++) {
            if (i == skip) continue;
            Direction d = dirs[i];
            BlockPos hc = c.offset(d, 11);       // centre de la cabane
            platform(out, hc.getX() - 3, hc.getZ() - 3, 7, 7, deck, surf, plank, log);
            walkway(out, c, d, 5, 11 - 3, deck, plank, fence, rnd);
            hut(out, hc, deck, rnd, d.getOpposite());
            placed++;
        }

        // ponton d'accostage 2×8 dans la direction libre
        for (int i = 5; i < 13; i++) {
            for (int w = -1; w <= 0; w++) {
                BlockPos p = c.offset(dockDir, i).offset(dockDir.rotateYClockwise(), w);
                out.put(new BlockPos(p.getX(), deck, p.getZ()), plank);
                if (i % 3 == 0 && w == 0) {
                    for (int y = surf - 4; y < deck; y++) out.putIfAbsent(new BlockPos(p.getX(), y, p.getZ()), log);
                }
            }
        }
        BlockPos dockEnd = c.offset(dockDir, 12);
        out.put(new BlockPos(dockEnd.getX(), deck + 1, dockEnd.getZ()), fence);
        out.put(new BlockPos(dockEnd.getX(), deck + 2, dockEnd.getZ()), Blocks.LANTERN.getDefaultState());

        // mobilier de place : tonneaux, coffre de butin, lanterne sur piquet
        out.put(new BlockPos(c.getX() + 2, deck + 1, c.getZ() + 2), Blocks.BARREL.getDefaultState());
        out.put(new BlockPos(c.getX() + 3, deck + 1, c.getZ() + 2), Blocks.BARREL.getDefaultState());
        out.put(new BlockPos(c.getX() - 3, deck + 1, c.getZ() - 3), fence);
        out.put(new BlockPos(c.getX() - 3, deck + 2, c.getZ() - 3), Blocks.LANTERN.getDefaultState());
        BlockPos chest = new BlockPos(c.getX() - 2, deck + 1, c.getZ() + 3);
        out.put(chest, Blocks.CHEST.getDefaultState());
        chestOut[0] = chest;
        villagerOut[0] = new BlockPos(c.getX(), deck + 1, c.getZ());
        return out;
    }

    /** plateforme de planches à {@code deck}, pilotis aux coins et tous les 3 blocs. */
    private static void platform(Map<BlockPos, BlockState> out, int x0, int z0, int w, int l,
                                 int deck, int surf, BlockState plank, BlockState log) {
        for (int dx = 0; dx < w; dx++) {
            for (int dz = 0; dz < l; dz++) {
                out.put(new BlockPos(x0 + dx, deck, z0 + dz), plank);
                boolean pile = (dx == 0 || dx == w - 1) && (dz % 3 == 0)
                        || (dz == 0 || dz == l - 1) && (dx % 3 == 0);
                if (pile) {
                    for (int y = surf - 6; y < deck; y++) {
                        out.putIfAbsent(new BlockPos(x0 + dx, y, z0 + dz), log);
                    }
                }
            }
        }
    }

    /** passerelle 2 de large avec garde-corps ponctuel et lanterne. */
    private static void walkway(Map<BlockPos, BlockState> out, BlockPos from, Direction d,
                                int start, int end, int deck, BlockState plank, BlockState fence, Random rnd) {
        for (int i = start; i <= end; i++) {
            BlockPos p = from.offset(d, i);
            out.putIfAbsent(new BlockPos(p.getX(), deck, p.getZ()), plank);
            BlockPos side = p.offset(d.rotateYClockwise());
            out.putIfAbsent(new BlockPos(side.getX(), deck, side.getZ()), plank);
            if (i == (start + end) / 2) {
                out.putIfAbsent(new BlockPos(side.getX(), deck + 1, side.getZ()), fence);
                out.putIfAbsent(new BlockPos(side.getX(), deck + 2, side.getZ()), Blocks.LANTERN.getDefaultState());
            }
        }
    }

    /** cabane de pêcheur 5×5 : murs planches, porte côté place, toit en escaliers. */
    private static void hut(Map<BlockPos, BlockState> out, BlockPos hc, int deck, Random rnd, Direction doorSide) {
        BlockState plank = Blocks.SPRUCE_PLANKS.getDefaultState();
        BlockState log = Blocks.SPRUCE_LOG.getDefaultState();
        int y0 = deck + 1;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                if (!edge) continue;
                boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                for (int y = 0; y < 3; y++) {
                    out.put(new BlockPos(hc.getX() + dx, y0 + y, hc.getZ() + dz), corner ? log : plank);
                }
            }
        }
        // porte : ouverture 1×2 face à la place
        BlockPos door = hc.offset(doorSide, 2);
        out.put(new BlockPos(door.getX(), y0, door.getZ()), Blocks.AIR.getDefaultState());
        out.put(new BlockPos(door.getX(), y0 + 1, door.getZ()), Blocks.AIR.getDefaultState());
        // toit : couronne d'escaliers vers l'intérieur + chapeau de planches
        for (Direction d : Direction.Type.HORIZONTAL) {
            for (int i = -2; i <= 2; i++) {
                BlockPos p = hc.offset(d, 2).offset(d.rotateYClockwise(), i);
                out.putIfAbsent(new BlockPos(p.getX(), y0 + 3, p.getZ()),
                        Blocks.SPRUCE_STAIRS.getDefaultState().with(StairsBlock.FACING, d.getOpposite()));
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                out.putIfAbsent(new BlockPos(hc.getX() + dx, y0 + 3, hc.getZ() + dz), plank);
            }
        }
        out.putIfAbsent(new BlockPos(hc.getX(), y0 + 4, hc.getZ()), Blocks.SPRUCE_SLAB.getDefaultState());
        // intérieur : tonneau + lanterne
        out.putIfAbsent(new BlockPos(hc.getX() + 1, y0, hc.getZ() + 1), Blocks.BARREL.getDefaultState());
        out.putIfAbsent(new BlockPos(hc.getX() - 1, y0 + 2, hc.getZ() - 1), Blocks.LANTERN.getDefaultState());
    }

    /** 1-2 villageois persistants sur la place (aucun doublon : box sondée avant). */
    private static void spawnVillagers(ServerWorld w, BlockPos at, Random rnd) {
        Box box = Box.of(at.toCenterPos(), 32, 16, 32);
        if (!w.getEntitiesByClass(VillagerEntity.class, box, e -> true).isEmpty()) return;
        int n = 1 + rnd.nextInt(2);
        for (int i = 0; i < n; i++) {
            VillagerEntity v = EntityType.VILLAGER.create(w);
            if (v == null) continue;
            v.refreshPositionAndAngles(at.getX() + 0.5 + i, at.getY(), at.getZ() + 0.5,
                    rnd.nextFloat() * 360f, 0);
            v.setPersistent();
            w.spawnEntity(v);
        }
    }

    // ── végétation / butin partagés ────────────────────────────────────
    private static final Block[] FLOWERS = {Blocks.DANDELION, Blocks.POPPY, Blocks.OXEYE_DAISY,
            Blocks.CORNFLOWER, Blocks.AZURE_BLUET};

    /** arbre à houppier (gabarit vanilla crédible) : tronc + boule de feuilles. */
    private static void canopyTree(Map<BlockPos, BlockState> out, BlockPos g,
                                   Block log, Block leaf, int trunkH, int leafR) {
        for (int y = 1; y <= trunkH; y++) out.put(g.up(y), log.getDefaultState());
        BlockState L = leaf.getDefaultState();
        if (L.contains(Properties.PERSISTENT)) L = L.with(Properties.PERSISTENT, true);
        int cy = g.getY() + trunkH;
        for (int dx = -leafR; dx <= leafR; dx++) {
            for (int dy = -1; dy <= leafR; dy++) {
                for (int dz = -leafR; dz <= leafR; dz++) {
                    double d = Math.sqrt(dx * dx + dy * dy * 1.3 + dz * dz);
                    if (d > leafR + 0.35) continue;
                    out.putIfAbsent(new BlockPos(g.getX() + dx, cy + dy, g.getZ() + dz), L);
                }
            }
        }
    }

    private static void scatter(Map<BlockPos, BlockState> out, Random rnd, List<BlockPos> tops,
                                Block[] pool, float chance) {
        for (BlockPos g : tops) {
            if (rnd.nextFloat() >= chance) continue;
            out.putIfAbsent(g.up(), pool[rnd.nextInt(pool.length)].getDefaultState());
        }
    }

    private static BlockPos pick(List<BlockPos> list, Random rnd) {
        return list.get(rnd.nextInt(list.size()));
    }

    /** butin : modeste au village (vivres + outillage), un peu mieux sur les grandes îles. */
    private static void fillChest(ServerWorld world, BlockPos chestP, Random rnd, Kind kind) {
        if (!(world.getBlockEntity(chestP) instanceof ChestBlockEntity ch)) return;
        if (kind == Kind.VILLAGE) {
            ch.setStack(10, new ItemStack(Items.BREAD, 3 + rnd.nextInt(4)));
            ch.setStack(12, new ItemStack(Items.COD, 2 + rnd.nextInt(4)));
            ch.setStack(14, new ItemStack(Items.STRING, 2 + rnd.nextInt(3)));
            if (rnd.nextFloat() < 0.5f) ch.setStack(16, new ItemStack(Items.FISHING_ROD, 1));
            if (rnd.nextFloat() < 0.4f) ch.setStack(11, new ItemStack(Items.EMERALD, 1 + rnd.nextInt(2)));
        } else {
            ch.setStack(11, new ItemStack(Items.OAK_SAPLING, 1 + rnd.nextInt(2)));
            ch.setStack(13, new ItemStack(Items.IRON_INGOT, 1 + rnd.nextInt(3)));
            if (rnd.nextFloat() < 0.35f) ch.setStack(15, new ItemStack(Items.EMERALD, 1 + rnd.nextInt(3)));
        }
    }

    // ── value-noise déterministe (même famille qu'Islands) ─────────────
    private static double noise(long seed, int x, int z, int cell) {
        int gx = Math.floorDiv(x, cell), gz = Math.floorDiv(z, cell);
        double fx = (x - gx * (double) cell) / cell, fz = (z - gz * (double) cell) / cell;
        double a = nrand(seed, gx, gz), b = nrand(seed, gx + 1, gz);
        double c = nrand(seed, gx, gz + 1), d = nrand(seed, gx + 1, gz + 1);
        double ux = fx * fx * (3 - 2 * fx), uz = fz * fz * (3 - 2 * fz);
        return a + (b - a) * ux + (c - a) * uz + (a - b - c + d) * ux * uz;
    }

    private static double nrand(long seed, int gx, int gz) {
        long h = seed ^ (gx * 341873128712L) ^ (gz * 132897987541L);
        h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
        h = (h ^ (h >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return ((h >>> 11) & 0xFFFFFF) / (double) 0xFFFFFF;
    }
}
