package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;

/**
 * Îles procédurales STYLÉES PAR RÉGION : lagon (sable+palmiers), jade
 * (herbe+chênes), abysses (roche noire+magma), brume (podzol+arbres morts),
 * glaces (neige+sapins). Deux modes : générées au chargement des chunks, ou
 * ÉMERGENT DE LA MER couche par couche devant le raft en voyage.
 */
public final class Islands {

    private record Pending(ServerWorld world, BlockPos center) {}

    private static final class Emerge {
        ServerWorld world;
        List<List<Map.Entry<BlockPos, BlockState>>> layers;
        BlockPos chest;
        BlockPos center;
        int layer = 0, cd = 0;
    }

    /** chantier d'île en cours : posé progressivement (budget par tick) pour ne
     *  jamais faire de pic de {@code setBlockState} sur un seul tick. */
    private static final class Build {
        ServerWorld world;
        List<Map.Entry<BlockPos, BlockState>> blocks;
        int idx = 0;
        BlockPos chest;
        long seed;
    }

    private static final Queue<Pending> QUEUE = new ArrayDeque<>();
    private static final List<Emerge> EMERGING = new ArrayList<>();
    private static final List<Build> BUILDING = new ArrayList<>();
    private static final int CELL = 8;
    /** plafond de la file d'attente (bornes la mémoire en exploration rapide). */
    private static final int QUEUE_CAP = 128;
    /** budget de pose par tick : une île ~3000 blocs se pose en ~6 ticks (0,3 s),
     *  quasi instantané à l'œil mais sans pic serveur. */
    private static final int BLOCKS_PER_TICK = 512;
    /** nb max de chantiers simultanés avant de temporiser la file. */
    private static final int MAX_BUILDING = 4;

    private Islands() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            ChunkPos cp = chunk.getPos();
            int cellX = Math.floorDiv(cp.x, CELL), cellZ = Math.floorDiv(cp.z, CELL);
            long seed = world.getSeed() ^ (cellX * 341873128712L + cellZ * 132897987541L);
            Random rnd = Random.create(seed);
            if (rnd.nextFloat() > 0.55f) return;
            int icx = cellX * CELL + 1 + rnd.nextInt(CELL - 2);
            int icz = cellZ * CELL + 1 + rnd.nextInt(CELL - 2);
            if (cp.x != icx || cp.z != icz) return;
            BlockPos center = new BlockPos(cp.getStartX() + 8, 0, cp.getStartZ() + 8);
            if (Math.abs(center.getX()) < 96 && Math.abs(center.getZ()) < 96) return;
            if (QUEUE.size() < QUEUE_CAP) QUEUE.add(new Pending(world, center));
        });
        Perf.tick("iles", srv -> {
            // ne démarre une nouvelle île que si le constructeur budgété respire
            if (!QUEUE.isEmpty() && BUILDING.size() < MAX_BUILDING) {
                Pending p = QUEUE.poll();
                // seulement près d'un joueur : pas d'avalanche de génération
                // proximité HORIZONTALE (getClosestPlayer est 3D : y=0 vs mer=384 ne matchait jamais)
                if (NearPlayer.within(p.world, p.center.getX(), p.center.getZ(), 200)) build(p.world, p.center);
            }
            tickBuild();
            tickEmerge();
        });
    }

    /** pose budgétée des chantiers d'îles (≤ {@link #BLOCKS_PER_TICK} blocs/tick). */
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
                fillChest(b.world, b.chest, Random.create(b.seed));
                BUILDING.remove(0);
            }
        }
    }

    // ── ARCHÉTYPES PAR RÉGION ──────────────────────────────────────────
    /** palette de terrain : surface / sous-couche / roche profonde / plage. */
    private record Terra(Block top, Block sub, Block deep, Block beach) {}

    private static Terra terra(int region) {
        return switch (region) {
            case SeaRegions.JADE -> new Terra(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.STONE, Blocks.GRAVEL);       // FORÊT
            case SeaRegions.ABYSSES -> new Terra(Blocks.STONE, Blocks.COBBLESTONE, Blocks.DEEPSLATE, Blocks.GRAVEL); // FALAISE
            case SeaRegions.BRUME -> new Terra(Blocks.PODZOL, Blocks.COARSE_DIRT, Blocks.STONE, Blocks.MUD);       // MARÉCAGE
            case SeaRegions.GLACES -> new Terra(Blocks.SNOW_BLOCK, Blocks.PACKED_ICE, Blocks.STONE, Blocks.ICE);   // GLACÉE
            default -> new Terra(Blocks.SAND, Blocks.SAND, Blocks.SANDSTONE, Blocks.SAND);                         // LAGON tropical
        };
    }

    private static int waterSurface(ServerWorld world, int x, int z) {
        // Part du sommet RÉEL de la colonne (heightmap) : indépendant du niveau
        // de mer (harbor:ocean = 384). L'ancien départ codé en dur à y=40 posait
        // les îles ~340 blocs sous l'eau → invisibles.
        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z);
        for (int y = top + 1; y >= world.getBottomY(); y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (world.getFluidState(p).isIn(FluidTags.WATER)) return y;   // 1re eau = surface
            if (world.getBlockState(p).isSolidBlock(world, p)) return -9999;
        }
        return -9999;
    }

    /**
     * PLAN COMPLET DE L'ÎLE (positions → états) + position du coffre. Forme
     * NATURELLE : contour et hauteur perturbés par un value-noise déterministe
     * (pas une galette ronde), plages en pente douce vers l'eau. Végétation,
     * butin et ambiance dépendent de l'ARCHÉTYPE de la région.
     */
    private static Map<BlockPos, BlockState> plan(ServerWorld world, BlockPos c, int surf,
                                                  Random rnd, BlockPos[] chestOut) {
        int region = SeaRegions.regionId(c.getX(), c.getZ());
        Terra t = terra(region);
        boolean cliffs = region == SeaRegions.ABYSSES;
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();

        int R = 8 + rnd.nextInt(7);              // rayon de base 8-14
        int peak = (cliffs ? 5 : 3) + R / 5;     // dôme (les falaises montent plus haut)
        long ns = world.getSeed() ^ c.asLong() ^ 0x151AD5EEDL;

        List<BlockPos> landTops = new ArrayList<>();   // sommets fermes (végétation/butin)

        for (int dx = -R - 2; dx <= R + 2; dx++) {
            for (int dz = -R - 2; dz <= R + 2; dz++) {
                // bord perturbé par le bruit → littoral irrégulier, jamais un cercle
                double edge = R * (0.72 + 0.5 * noise(ns, c.getX() + dx, c.getZ() + dz, 7));
                double dist = Math.hypot(dx, dz);
                if (dist > edge) continue;
                double n = dist / edge;                              // 0 centre → 1 bord
                double dome = Math.cos(n * Math.PI / 2);
                double bump = (noise(ns ^ 0x9E37L, c.getX() + dx, c.getZ() + dz, 5) - 0.5) * 2.0;
                int top = surf + 1 + (int) Math.round(dome * peak + bump * dome * (cliffs ? 2.5 : 1.5));
                boolean beach = n > 0.7;
                if (beach) top = Math.min(top, surf + 1);            // plage au ras de l'eau (pente douce)

                for (int y = surf - 6; y <= top; y++) {
                    Block b;
                    if (y == top) b = beach ? t.beach() : t.top();
                    else if (y >= top - 2) b = beach ? t.beach() : t.sub();
                    else b = t.deep();
                    if (cliffs && y < top - 1 && rnd.nextFloat() < 0.05f) b = oreVein(rnd);  // minerai apparent
                    out.put(new BlockPos(c.getX() + dx, y, c.getZ() + dz), b.getDefaultState());
                }
                if (!beach && top > surf + 1) landTops.add(new BlockPos(c.getX() + dx, top, c.getZ() + dz));
            }
        }

        vegetate(out, rnd, region, landTops);
        placeLoot(out, rnd, region, landTops, c, surf, chestOut);
        return out;
    }

    // ── minerai apparent des falaises d'abysses ─────────────────────────
    private static Block oreVein(Random rnd) {
        float r = rnd.nextFloat();
        if (r < 0.42f) return Blocks.COAL_ORE;
        if (r < 0.72f) return Blocks.IRON_ORE;
        if (r < 0.90f) return Blocks.COPPER_ORE;
        return gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE;
    }

    // ── végétation cohérente par archétype ─────────────────────────────
    private static final Block[] FLOWERS = {Blocks.DANDELION, Blocks.POPPY, Blocks.OXEYE_DAISY,
            Blocks.CORNFLOWER, Blocks.ALLIUM, Blocks.AZURE_BLUET};

    private static void vegetate(Map<BlockPos, BlockState> out, Random rnd, int region,
                                 List<BlockPos> tops) {
        if (tops.isEmpty()) return;
        switch (region) {
            case SeaRegions.JADE -> {   // FORÊT : chênes/bouleaux + sous-bois
                int trees = 4 + rnd.nextInt(5);
                for (int i = 0; i < trees; i++) {
                    BlockPos g = pick(tops, rnd);
                    boolean birch = rnd.nextFloat() < 0.4f;
                    canopyTree(out, g, birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG,
                            birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES,
                            4 + rnd.nextInt(3), 2 + rnd.nextInt(2));
                }
                scatter(out, rnd, tops, new Block[]{Blocks.SHORT_GRASS, Blocks.FERN, Blocks.SHORT_GRASS}, 0.22f);
                scatter(out, rnd, tops, FLOWERS, 0.06f);
            }
            case SeaRegions.LAGON -> {   // TROPICALE : palmiers, bananiers, fleurs
                int palms = 3 + rnd.nextInt(4);
                for (int i = 0; i < palms; i++) palm(out, rnd, pick(tops, rnd));
                int bananas = 2 + rnd.nextInt(3);
                for (int i = 0; i < bananas; i++) {
                    BlockPos g = pick(tops, rnd);
                    out.putIfAbsent(g.up(), gg.echelon.harbor.HarborBlocks.BANANA_PALM.getDefaultState());
                }
                scatter(out, rnd, tops, new Block[]{Blocks.SHORT_GRASS}, 0.10f);
                scatter(out, rnd, tops, FLOWERS, 0.05f);
            }
            case SeaRegions.ABYSSES -> {   // FALAISE : chicots morts + toiles
                int snags = 1 + rnd.nextInt(3);
                for (int i = 0; i < snags; i++) {
                    BlockPos g = pick(tops, rnd);
                    int h = 3 + rnd.nextInt(3);
                    for (int y = 1; y <= h; y++) out.putIfAbsent(g.up(y), Blocks.SPRUCE_LOG.getDefaultState());
                    if (rnd.nextBoolean()) out.putIfAbsent(g.up(h + 1), Blocks.COBWEB.getDefaultState());
                }
                scatter(out, rnd, tops, new Block[]{Blocks.DEAD_BUSH, Blocks.COBWEB}, 0.10f);
            }
            case SeaRegions.BRUME -> {   // MARÉCAGE : palétuviers, buissons morts
                int trees = 2 + rnd.nextInt(3);
                for (int i = 0; i < trees; i++) {
                    BlockPos g = pick(tops, rnd);
                    canopyTree(out, g, Blocks.MANGROVE_LOG, Blocks.MANGROVE_LEAVES,
                            4 + rnd.nextInt(2), 2);
                    // racines aériennes au pied
                    for (Direction d : Direction.Type.HORIZONTAL) {
                        if (rnd.nextFloat() < 0.6f) out.putIfAbsent(g.offset(d).up(), Blocks.MANGROVE_ROOTS.getDefaultState());
                    }
                }
                scatter(out, rnd, tops, new Block[]{Blocks.DEAD_BUSH, Blocks.FERN, Blocks.COBWEB}, 0.16f);
            }
            default -> {   // GLACES : sapins enneigés + tapis de neige
                int trees = 2 + rnd.nextInt(3);
                for (int i = 0; i < trees; i++) {
                    BlockPos g = pick(tops, rnd);
                    canopyTree(out, g, Blocks.SPRUCE_LOG, Blocks.SPRUCE_LEAVES, 4 + rnd.nextInt(3), 2);
                }
                // couche de neige par-dessus les sommets nus
                for (BlockPos g : tops) {
                    if (rnd.nextFloat() < 0.4f) out.putIfAbsent(g.up(),
                            Blocks.SNOW.getDefaultState().with(Properties.LAYERS, 1 + rnd.nextInt(2)));
                }
            }
        }
    }

    /** arbre à houppier : tronc + boule de feuilles aplatie (persistantes). */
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

    /** palmier tropical : tronc de jungle penché + palmes étalées. */
    private static void palm(Map<BlockPos, BlockState> out, Random rnd, BlockPos g) {
        int h = 5 + rnd.nextInt(3);
        Direction lean = Direction.fromHorizontal(rnd.nextInt(4));
        BlockPos p = g.up();
        for (int y = 0; y < h; y++) {
            if (y > h - 3) p = p.offset(lean);
            out.put(p, Blocks.JUNGLE_LOG.getDefaultState());
            p = p.up();
        }
        BlockPos crown = p.down();
        BlockState leaf = Blocks.JUNGLE_LEAVES.getDefaultState().with(Properties.PERSISTENT, true);
        out.putIfAbsent(crown.up(), leaf);
        for (Direction d : Direction.Type.HORIZONTAL) {
            out.putIfAbsent(crown.offset(d), leaf);
            out.putIfAbsent(crown.offset(d, 2), leaf);
            out.putIfAbsent(crown.offset(d, 2).down(), leaf);
        }
    }

    /** parsème de petites plantes le dessus des sommets fermes. */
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

    /** coffre caché + petit campement d'ambiance (feu de camp + lanterne). */
    private static void placeLoot(Map<BlockPos, BlockState> out, Random rnd, int region,
                                  List<BlockPos> tops, BlockPos c, int surf, BlockPos[] chestOut) {
        BlockPos g = tops.isEmpty() ? new BlockPos(c.getX(), surf + 1, c.getZ()) : pick(tops, rnd);
        BlockPos chest = g.up();
        out.put(chest, Blocks.CHEST.getDefaultState());   // remplace ce qui a poussé là
        chestOut[0] = chest;
        // campement : feu de camp + piquet-lanterne (ambiance + un peu de lumière)
        out.putIfAbsent(g.add(1, 1, 0), Blocks.CAMPFIRE.getDefaultState());
        out.putIfAbsent(g.add(-1, 1, 1), Blocks.SPRUCE_FENCE.getDefaultState());
        out.putIfAbsent(g.add(-1, 2, 1), Blocks.LANTERN.getDefaultState());
    }

    // ── value-noise déterministe (même famille que OceanStructures) ─────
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

    private static void fillChest(ServerWorld world, BlockPos chestP, Random rnd) {
        if (world.getBlockEntity(chestP) instanceof ChestBlockEntity ch) {
            ch.setStack(10, new ItemStack(Items.EMERALD, 3 + rnd.nextInt(6)));
            ch.setStack(12, new ItemStack(Items.IRON_INGOT, 2 + rnd.nextInt(4)));
            ch.setStack(14, new ItemStack(Items.GUNPOWDER, 3 + rnd.nextInt(5)));
            if (rnd.nextFloat() < 0.35f) ch.setStack(16, new ItemStack(gg.echelon.harbor.HarborBlocks.RUM_BOTTLE, 2));
            if (rnd.nextFloat() < 0.30f) ch.setStack(11, new ItemStack(gg.echelon.harbor.HarborBlocks.BANANA_PALM_ITEM, 1));
            if (rnd.nextFloat() < 0.20f) ch.setStack(13, new ItemStack(gg.echelon.harbor.HarborBlocks.TREASURE_MAP, 1));
        }
    }

    /** met en file un chantier d'île (posé ensuite en budget par {@link #tickBuild}). */
    private static void build(ServerWorld world, BlockPos c) {
        int surf = waterSurface(world, c.getX(), c.getZ());
        if (surf == -9999) return;
        Random rnd = Random.create(c.asLong());
        BlockPos[] chest = new BlockPos[1];
        // ~4 000-10 000 entrées de LinkedHashMap construites sur UN tick : c'est le
        // sous-bloc le plus lourd du système « iles », mesuré à part.
        @SuppressWarnings("unchecked")
        Map<BlockPos, BlockState>[] box = new Map[1];
        Perf.time("iles-plan", () -> box[0] = plan(world, c, surf, rnd, chest));
        Map<BlockPos, BlockState> p = box[0];
        Build b = new Build();
        b.world = world;
        b.blocks = new ArrayList<>(p.entrySet());   // ordre du plan (bas→haut par colonne)
        b.chest = chest[0];
        b.seed = c.asLong();
        BUILDING.add(b);
    }

    /** ÉMERSION : l'île sort de la mer couche par couche, devant les joueurs. */
    public static void emergeAt(ServerWorld world, BlockPos c) {
        int surf = waterSurface(world, c.getX(), c.getZ());
        if (surf == -9999) return;
        Random rnd = Random.create(c.asLong());
        BlockPos[] chest = new BlockPos[1];
        Map<BlockPos, BlockState> p = plan(world, c, surf, rnd, chest);

        TreeMap<Integer, List<Map.Entry<BlockPos, BlockState>>> byY = new TreeMap<>();
        for (var e : p.entrySet()) {
            byY.computeIfAbsent(e.getKey().getY(), k -> new ArrayList<>()).add(e);
        }
        Emerge em = new Emerge();
        em.world = world;
        em.layers = new ArrayList<>(byY.values());
        em.chest = chest[0];
        em.center = new BlockPos(c.getX(), surf, c.getZ());
        EMERGING.add(em);
        world.playSound(null, em.center, SoundEvents.ENTITY_ELDER_GUARDIAN_AMBIENT,
                SoundCategory.AMBIENT, 1.2f, 0.4f);
    }

    private static void tickEmerge() {
        for (int i = EMERGING.size() - 1; i >= 0; i--) {
            Emerge em = EMERGING.get(i);
            if (--em.cd > 0) continue;
            em.cd = 5;   // une couche toutes les 0,25 s
            if (em.layer >= em.layers.size()) {
                fillChest(em.world, em.chest, Random.create(em.center.asLong()));
                em.world.playSound(null, em.center, SoundEvents.ENTITY_PLAYER_SPLASH,
                        SoundCategory.AMBIENT, 1.2f, 0.7f);
                EMERGING.remove(i);
                continue;
            }
            for (var e : em.layers.get(em.layer)) {
                em.world.setBlockState(e.getKey(), e.getValue(), 2 | 16);
            }
            em.layer++;
            em.world.spawnParticles(ParticleTypes.SPLASH,
                    em.center.getX() + 0.5, em.center.getY() + 1, em.center.getZ() + 0.5,
                    60, 7, 1.2, 7, 0.12);
            em.world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP,
                    em.center.getX() + 0.5, em.center.getY() - 1, em.center.getZ() + 0.5,
                    25, 6, 1, 6, 0.05);
            if (em.layer % 3 == 0) {
                em.world.playSound(null, em.center, SoundEvents.BLOCK_GRAVEL_BREAK,
                        SoundCategory.AMBIENT, 1f, 0.5f);
            }
        }
    }
}
