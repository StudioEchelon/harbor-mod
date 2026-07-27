package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.random.Random;

import java.util.ArrayDeque;

/**
 * LE MINAGE, C'EST LA PLONGÉE : filons semés dans le fond de l'océan
 * (charbon, cuivre, fer, or, redstone, diamant, Echelonium). Casque de
 * plongée + pioche → descends chercher ta fortune à 46 blocs sous la houle.
 */
public final class FloorOres {

    private record Pending(ServerWorld world, ChunkPos pos) {}

    private static final ArrayDeque<Pending> QUEUE = new ArrayDeque<>();

    private FloorOres() {}

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            if (QUEUE.size() < 128) QUEUE.add(new Pending(world, chunk.getPos()));
        });
        Perf.tick("floor-ores", srv -> {
            for (int n = 0; n < 2 && !QUEUE.isEmpty(); n++) {
                Pending p = QUEUE.poll();
                // proximité HORIZONTALE (voir NearPlayer : la variante 3D ne matchait jamais)
                if (!NearPlayer.within(p.world, p.pos.getCenterX(), p.pos.getCenterZ(), 160)) continue;
                seed(p.world, p.pos);
            }
        });
    }

    private static void seed(ServerWorld world, ChunkPos cp) {
        // déterministe par chunk : re-semer un chunk déjà fait ne change rien
        Random rnd = Random.create(world.getSeed() ^ cp.toLong() ^ 0x0BE5L);
        int bottom = world.getBottomY();
        int blobs = 5 + rnd.nextInt(5);
        for (int i = 0; i < blobs; i++) {
            int x = cp.getStartX() + rnd.nextInt(15);   // 15: le +1 du blob reste DANS le chunk (pas de sync-load voisin)
            int z = cp.getStartZ() + rnd.nextInt(15);
            // fond marin en relief : trouver le plancher réel de la colonne
            // (plus un offset fixe depuis bedrock — le fond varie désormais)
            // PERF : départ au haut de la BANDE DE FOND connue (-10), pas au sommet
            // de la colonne (384). Avant : 428 getFluidState (+ 428 BlockPos alloués)
            // par blob, × ~7,5 blobs × 2 chunks/tick = ~6 400 lookups/tick en continu.
            // cf. SeaFloorRelief.SCAN_TOP.
            int top = Math.min(world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, x, z),
                    SeaFloorRelief.SCAN_TOP);
            int floor = top;
            BlockPos.Mutable fm = new BlockPos.Mutable();
            while (floor > bottom + 2 && world.getFluidState(fm.set(x, floor - 1, z))
                    .isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
                floor--;
            }
            int y = floor - 1 - rnd.nextInt(10);
            if (y <= bottom + 1) continue;
            Block ore = pick(rnd, floor - y);
            int size = 1 + rnd.nextInt(4);
            for (int b = 0; b < size; b++) {
                BlockPos p = new BlockPos(x + rnd.nextInt(2), y + rnd.nextInt(2), z + rnd.nextInt(2));
                var st = world.getBlockState(p);
                if (st.isOf(Blocks.STONE)) {
                    world.setBlockState(p, ore.getDefaultState(), 2 | 16);
                } else if (st.isOf(Blocks.DEEPSLATE)) {
                    world.setBlockState(p, deepVariant(ore).getDefaultState(), 2 | 16);
                }
            }
        }
    }

    private static Block pick(Random rnd, int depthFromBottom) {
        float r = rnd.nextFloat();
        if (r < 0.33f) return Blocks.COAL_ORE;
        if (r < 0.53f) return Blocks.COPPER_ORE;
        if (r < 0.71f) return Blocks.IRON_ORE;
        if (r < 0.79f) return Blocks.GOLD_ORE;
        if (r < 0.855f) return Blocks.REDSTONE_ORE;
        // les 5 gemmes Harbor : ~1,5 % chacune
        if (r < 0.87f) return gg.echelon.harbor.HarborOres.LARIMAR.ore();
        if (r < 0.885f) return gg.echelon.harbor.HarborOres.RHODONITE.ore();
        if (r < 0.90f) return gg.echelon.harbor.HarborOres.MALACHITE.ore();
        if (r < 0.915f) return gg.echelon.harbor.HarborOres.AMBER.ore();
        if (r < 0.93f) return gg.echelon.harbor.HarborOres.SPHENE.ore();
        if (r < 0.965f && depthFromBottom <= 6) return Blocks.DIAMOND_ORE;
        if (r < 0.985f) return gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE;
        return Blocks.LAPIS_ORE;
    }

    private static Block deepVariant(Block ore) {
        if (ore == Blocks.COAL_ORE) return Blocks.DEEPSLATE_COAL_ORE;
        if (ore == Blocks.COPPER_ORE) return Blocks.DEEPSLATE_COPPER_ORE;
        if (ore == Blocks.IRON_ORE) return Blocks.DEEPSLATE_IRON_ORE;
        if (ore == Blocks.GOLD_ORE) return Blocks.DEEPSLATE_GOLD_ORE;
        if (ore == Blocks.REDSTONE_ORE) return Blocks.DEEPSLATE_REDSTONE_ORE;
        if (ore == Blocks.DIAMOND_ORE) return Blocks.DEEPSLATE_DIAMOND_ORE;
        if (ore == Blocks.LAPIS_ORE) return Blocks.DEEPSLATE_LAPIS_ORE;
        return ore;   // echelonium : même bloc partout
    }
}
