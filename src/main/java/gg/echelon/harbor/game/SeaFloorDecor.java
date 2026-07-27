package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.Heightmap;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * DÉCOR DU FOND MARIN — habille le plancher de {@code harbor:ocean} selon la
 * région ({@link SeaRegions}) et la profondeur : forêts de kelp denses, tapis
 * d'algues, récifs de corail colorés (eaux chaudes), rochers/canyons, et
 * balises luminescentes (sea pickles) qui percent l'obscurité des ABYSSES —
 * autant de raisons de sortir la lampe de plongée.
 *
 * <p>PERF (zéro-lag, budget partagé) : même moteur budgété que {@link Islands}
 * et {@link OceanStructures}. Une file plafonnée est alimentée au chunk-load,
 * chaque chunk proche d'un joueur produit un PLAN de blocs trié bas→haut, posé
 * ensuite à raison de {@link #BLOCKS_PER_TICK} blocs/tick MAX, tous mondes
 * confondus. On ne pose QUE par-dessus de l'eau (on ne réécrit jamais un bloc
 * solide) : minerais de {@link FloorOres}, épaves de {@link Wrecks} et relief
 * de {@link SeaFloorRelief} restent intacts, et la génération est idempotente
 * (re-poser un chunk déjà décoré ne change rien).</p>
 */
public final class SeaFloorDecor {

    /** plafond de la file (borne la mémoire en exploration rapide). */
    private static final int QUEUE_CAP = 96;
    /** budget de pose GLOBAL par tick (tous mondes/joueurs) — cf. OceanStructures. */
    private static final int BLOCKS_PER_TICK = 48;
    /** plafond dur de blocs de décor par chunk (borne le pic d'un seul chunk). */
    private static final int MAX_BLOCKS_PER_CHUNK = 64;
    /** on ne décore qu'autour d'un joueur (pas d'avalanche de génération). */
    private static final int PLAYER_RANGE = 192;
    /** hauteur max d'une colonne de kelp (jamais jusqu'à crever la surface). */
    private static final int KELP_MAX = 14;

    private static final class Task {
        ServerWorld world;
        ChunkPos cp;
        List<Map.Entry<BlockPos, BlockState>> blocks;
        int idx = 0;
        boolean planned = false;
    }

    private static final ArrayDeque<Task> QUEUE = new ArrayDeque<>();

    private SeaFloorDecor() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            if (QUEUE.size() >= QUEUE_CAP) return;
            Task t = new Task();
            t.world = world;
            t.cp = chunk.getPos();
            QUEUE.add(t);
        });
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("seadecor", SeaFloorDecor::tickBuild));
    }

    /** pose budgétée : ≤ {@link #BLOCKS_PER_TICK} blocs/tick, tous mondes confondus. */
    private static void tickBuild() {
        int budget = BLOCKS_PER_TICK;
        // PERF — plafond de PLANIFICATIONS par tick. Avant : un plan qui retourne
        // false ne consommait AUCUN budget, donc la boucle enchaînait autant de
        // plans qu'il y avait de chunks en file (jusqu'à 96) sur un seul tick.
        // Chaque plan fait ~150 sondages de colonne → freeze franc. 2 max.
        int plans = 2;
        while (budget > 0 && !QUEUE.isEmpty()) {
            Task t = QUEUE.peek();
            if (!t.planned) {
                if (plans <= 0) return;
                QUEUE.poll();
                // seulement près d'un joueur : sinon on abandonne (re-proposé au rechargement)
                // proximité HORIZONTALE (voir NearPlayer : la variante 3D ne matchait jamais)
                if (!NearPlayer.within(t.world, t.cp.getCenterX(), t.cp.getCenterZ(), PLAYER_RANGE)) continue;
                if (!t.world.isChunkLoaded(t.cp.x, t.cp.z)) continue;
                plans--;
                final Task ft = t;
                final boolean[] ok = new boolean[1];
                Perf.time("seadecor-plan", () -> ok[0] = plan(ft));
                if (!ok[0]) continue;   // rien à poser ici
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
                // ON NE POSE QUE DANS L'EAU : ne réécrit jamais minerais/épaves/relief,
                // et rend la génération idempotente (re-poser = no-op).
                if (!t.world.getBlockState(p).isOf(Blocks.WATER)) continue;
                t.world.setBlockState(p, e.getValue(), 2 | 16);
            }
            if (t.idx >= t.blocks.size()) QUEUE.poll();
        }
    }

    /** construit le plan de décor du chunk (trié bas→haut). false = rien à poser. */
    private static boolean plan(Task t) {
        ServerWorld w = t.world;
        ChunkPos cp = t.cp;
        int region = SeaRegions.regionId(cp.getCenterX(), cp.getCenterZ());
        // déterministe par chunk : re-planifier donne exactement le même décor
        Random rnd = Random.create(w.getSeed() ^ cp.toLong() ^ 0x5EADEC0DL);

        java.util.LinkedHashMap<BlockPos, BlockState> out = new java.util.LinkedHashMap<>();

        // ── budgets de features par région (× densité) ────────────────
        int kelpClusters, coralPatches, rockClusters, seagrassScatter, pickleSpots;
        switch (region) {
            case SeaRegions.LAGON -> {   // lagon chaud : récif vivant et coloré
                kelpClusters = 1 + rnd.nextInt(2);
                coralPatches = 1 + rnd.nextInt(2);
                rockClusters = rnd.nextInt(1);
                seagrassScatter = 6 + rnd.nextInt(6);
                pickleSpots = 1 + rnd.nextInt(2);
            }
            case SeaRegions.JADE -> {    // mer de jade : grandes forêts de kelp
                kelpClusters = 2 + rnd.nextInt(2);
                coralPatches = rnd.nextInt(2);
                rockClusters = rnd.nextInt(2);
                seagrassScatter = 5 + rnd.nextInt(5);
                pickleSpots = rnd.nextInt(2);
            }
            case SeaRegions.ABYSSES -> { // abysses : sombre, rocheux, rares balises
                kelpClusters = rnd.nextInt(2);
                coralPatches = 0;
                rockClusters = 1 + rnd.nextInt(2);
                seagrassScatter = 2 + rnd.nextInt(3);
                pickleSpots = 1 + rnd.nextInt(2);   // percent le noir → intérêt de la lampe
            }
            case SeaRegions.BRUME -> {   // brume : troubles, algues et rochers
                kelpClusters = rnd.nextInt(2);
                coralPatches = 0;
                rockClusters = 1 + rnd.nextInt(2);
                seagrassScatter = 4 + rnd.nextInt(4);
                pickleSpots = rnd.nextInt(1);
            }
            default -> {                 // glaces : froid et clairsemé
                kelpClusters = rnd.nextInt(2);
                coralPatches = 0;
                rockClusters = 1 + rnd.nextInt(2);
                seagrassScatter = 2 + rnd.nextInt(3);
                pickleSpots = rnd.nextInt(1);
            }
        }

        for (int i = 0; i < kelpClusters && out.size() < MAX_BLOCKS_PER_CHUNK; i++) kelpForest(w, cp, rnd, out, region);
        for (int i = 0; i < coralPatches && out.size() < MAX_BLOCKS_PER_CHUNK; i++) coralPatch(w, cp, rnd, out);
        for (int i = 0; i < rockClusters && out.size() < MAX_BLOCKS_PER_CHUNK; i++) rockCluster(w, cp, rnd, out, region);
        for (int i = 0; i < seagrassScatter && out.size() < MAX_BLOCKS_PER_CHUNK; i++) seagrass(w, cp, rnd, out);
        for (int i = 0; i < pickleSpots && out.size() < MAX_BLOCKS_PER_CHUNK; i++) seaPickles(w, cp, rnd, out, region);

        if (out.isEmpty()) return false;
        List<Map.Entry<BlockPos, BlockState>> list = new ArrayList<>(out.entrySet());
        list.sort(java.util.Comparator.comparingInt(e -> e.getKey().getY()));   // bas→haut
        t.blocks = list;
        return true;
    }

    // ── recherche du fond : 1er bloc d'eau au-dessus du solide, ou -9999 ──
    private static int firstWaterY(ServerWorld w, int x, int z) {
        int bottom = w.getBottomY();
        // PERF : on part du haut de la BANDE DE FOND connue (-10) et non du sommet
        // de la colonne (384) : 428 itérations de getFluidState → ≤ 34.
        // cf. SeaFloorRelief.SCAN_TOP.
        int y = Math.min(w.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z), SeaFloorRelief.SCAN_TOP);
        BlockPos.Mutable m = new BlockPos.Mutable();
        while (y > bottom + 2 && w.getFluidState(m.set(x, y - 1, z)).isIn(FluidTags.WATER)) y--;
        // y = 1er bloc d'eau ; y-1 doit être solide (le plancher)
        if (!w.getBlockState(m.set(x, y - 1, z)).isSolidBlock(w, m)) return -9999;
        if (!w.getFluidState(m.set(x, y, z)).isIn(FluidTags.WATER)) return -9999;
        return y;
    }

    /** hauteur d'eau disponible au-dessus de {@code baseY} (plafonnée). */
    private static int waterAbove(ServerWorld w, int x, int baseY, int z, int cap) {
        BlockPos.Mutable m = new BlockPos.Mutable();
        int h = 0;
        while (h < cap && w.getFluidState(m.set(x, baseY + h, z)).isIn(FluidTags.WATER)) h++;
        return h;
    }

    /** x/z aléatoires DANS le chunk (0..14 : le +1 des blobs reste dans le chunk). */
    private static int inChunkX(ChunkPos cp, Random rnd) { return cp.getStartX() + rnd.nextInt(15); }
    private static int inChunkZ(ChunkPos cp, Random rnd) { return cp.getStartZ() + rnd.nextInt(15); }

    // ── FORÊT DE KELP : grappe dense de tiges de hauteurs variées ────────
    private static void kelpForest(ServerWorld w, ChunkPos cp, Random rnd,
                                   Map<BlockPos, BlockState> out, int region) {
        int cx = inChunkX(cp, rnd), cz = inChunkZ(cp, rnd);
        int stalks = 4 + rnd.nextInt(5);
        BlockState plant = Blocks.KELP_PLANT.getDefaultState();
        BlockState tip = Blocks.KELP.getDefaultState();
        for (int s = 0; s < stalks; s++) {
            int x = cx + rnd.nextInt(3) - 1, z = cz + rnd.nextInt(3) - 1;
            if ((x >> 4) != cp.x || (z >> 4) != cp.z) continue;   // reste dans le chunk (pas de sync-load)
            int base = firstWaterY(w, x, z);
            if (base == -9999) continue;
            int room = waterAbove(w, x, base, z, KELP_MAX + 2) - 2;   // laisse 2 blocs sous la surface
            if (room < 3) continue;
            int h = 3 + rnd.nextInt(Math.max(1, room - 2));
            for (int i = 0; i < h - 1; i++) out.put(new BlockPos(x, base + i, z), plant);
            out.put(new BlockPos(x, base + h - 1, z), tip);
        }
    }

    // ── RÉCIF DE CORAIL : monticule de coraux colorés + éventails ────────
    private static final Block[] CORAL_BLOCKS = {
            Blocks.TUBE_CORAL_BLOCK, Blocks.BRAIN_CORAL_BLOCK, Blocks.BUBBLE_CORAL_BLOCK,
            Blocks.FIRE_CORAL_BLOCK, Blocks.HORN_CORAL_BLOCK};
    private static final Block[] CORAL_FANS = {
            Blocks.TUBE_CORAL_FAN, Blocks.BRAIN_CORAL_FAN, Blocks.BUBBLE_CORAL_FAN,
            Blocks.FIRE_CORAL_FAN, Blocks.HORN_CORAL_FAN};

    private static void coralPatch(ServerWorld w, ChunkPos cp, Random rnd,
                                   Map<BlockPos, BlockState> out) {
        int cx = inChunkX(cp, rnd), cz = inChunkZ(cp, rnd);
        int r = 1 + rnd.nextInt(2);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int x = cx + dx, z = cz + dz;
                if ((x >> 4) != cp.x || (z >> 4) != cp.z) continue;
                if (Math.hypot(dx, dz) > r + 0.4) continue;
                int base = firstWaterY(w, x, z);
                if (base == -9999) continue;
                if (waterAbove(w, x, base, z, 4) < 3) continue;
                int hillY = base + rnd.nextInt(2);   // petit monticule
                int c = rnd.nextInt(CORAL_BLOCKS.length);
                for (int y = base; y <= hillY; y++) {
                    out.put(new BlockPos(x, y, z), CORAL_BLOCKS[c].getDefaultState());
                }
                // couronnement : éventail ou pousse dressée
                if (rnd.nextFloat() < 0.7f) {
                    out.put(new BlockPos(x, hillY + 1, z),
                            CORAL_FANS[c].getDefaultState().with(Properties.WATERLOGGED, true));
                } else {
                    out.put(new BlockPos(x, hillY + 1, z), Blocks.SEA_PICKLE.getDefaultState()
                            .with(Properties.PICKLES, 1 + rnd.nextInt(4))
                            .with(Properties.WATERLOGGED, true));
                }
            }
        }
    }

    // ── ROCHERS / CANYON : petit tas de pierre selon la région ───────────
    private static void rockCluster(ServerWorld w, ChunkPos cp, Random rnd,
                                    Map<BlockPos, BlockState> out, int region) {
        int cx = inChunkX(cp, rnd), cz = inChunkZ(cp, rnd);
        Block[] rock = switch (region) {
            case SeaRegions.ABYSSES -> new Block[]{Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE, Blocks.TUFF, Blocks.DRIPSTONE_BLOCK};
            case SeaRegions.GLACES -> new Block[]{Blocks.PACKED_ICE, Blocks.BLUE_ICE, Blocks.STONE, Blocks.GRAVEL};
            case SeaRegions.BRUME -> new Block[]{Blocks.STONE, Blocks.MOSSY_COBBLESTONE, Blocks.GRAVEL, Blocks.ANDESITE};
            default -> new Block[]{Blocks.STONE, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.ANDESITE};
        };
        int r = 1 + rnd.nextInt(2);
        int height = 2 + rnd.nextInt(3);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int x = cx + dx, z = cz + dz;
                if ((x >> 4) != cp.x || (z >> 4) != cp.z) continue;
                double d = Math.hypot(dx, dz) / (r + 0.5);
                if (d > 1) continue;
                int base = firstWaterY(w, x, z);
                if (base == -9999) continue;
                int top = base + (int) Math.round(height * (1 - d)) - 1;
                for (int y = base; y <= top; y++) {
                    out.put(new BlockPos(x, y, z), rock[rnd.nextInt(rock.length)].getDefaultState());
                }
                // pointe de dripstone sur les rochers d'abysses (canyon vertical)
                if (region == SeaRegions.ABYSSES && dx == 0 && dz == 0 && rnd.nextFloat() < 0.5f
                        && waterAbove(w, x, top + 1, z, 2) >= 1) {
                    out.put(new BlockPos(x, top + 1, z), Blocks.POINTED_DRIPSTONE.getDefaultState());
                }
            }
        }
    }

    // ── ALGUES : brins de seagrass épars sur le plancher ────────────────
    private static void seagrass(ServerWorld w, ChunkPos cp, Random rnd,
                                 Map<BlockPos, BlockState> out) {
        int x = inChunkX(cp, rnd), z = inChunkZ(cp, rnd);
        int base = firstWaterY(w, x, z);
        if (base == -9999) return;
        out.put(new BlockPos(x, base, z), Blocks.SEAGRASS.getDefaultState());
    }

    // ── SEA PICKLES : grappes luminescentes (balises dans le noir) ──────
    private static void seaPickles(ServerWorld w, ChunkPos cp, Random rnd,
                                   Map<BlockPos, BlockState> out, int region) {
        int x = inChunkX(cp, rnd), z = inChunkZ(cp, rnd);
        int base = firstWaterY(w, x, z);
        if (base == -9999) return;
        // les abysses en portent plus (plus de lumière ponctuelle dans le noir)
        int n = region == SeaRegions.ABYSSES ? 2 + rnd.nextInt(3) : 1 + rnd.nextInt(4);
        out.put(new BlockPos(x, base, z), Blocks.SEA_PICKLE.getDefaultState()
                .with(Properties.PICKLES, n).with(Properties.WATERLOGGED, true));
    }
}
