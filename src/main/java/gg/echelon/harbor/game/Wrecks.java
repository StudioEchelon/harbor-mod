package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

/**
 * ÉPAVES SOUS-MARINES : posées sur le fond de l'océan (~1 par zone de 6×6
 * chunks), coque brisée, coffre englouti, noyés de garde. Détectables au SONAR.
 * Positions 100 % déterministes → le sonar les trouve sans rien persister.
 */
public final class Wrecks {

    private static final int CELL = 6;

    private Wrecks() {}

    /** position d'épave de la cellule, ou null. Déterministe. */
    public static BlockPos wreckInCell(ServerWorld world, int cellX, int cellZ) {
        long seed = world.getSeed() ^ (cellX * 668265263L) ^ (cellZ * 374761393L) ^ 0x5EA1L;
        Random rnd = Random.create(seed);
        if (rnd.nextFloat() > 0.5f) return null;
        int x = (cellX * CELL + rnd.nextInt(CELL)) * 16 + 8;
        int z = (cellZ * CELL + rnd.nextInt(CELL)) * 16 + 8;
        return new BlockPos(x, 0, z);
    }

    /** épave la plus proche dans un rayon (en blocs), pour le sonar. */
    public static BlockPos nearest(ServerWorld world, BlockPos from, int radius) {
        BlockPos best = null;
        double bd = radius;
        int c0x = Math.floorDiv(from.getX() >> 4, CELL), c0z = Math.floorDiv(from.getZ() >> 4, CELL);
        int span = radius / (CELL * 16) + 1;
        for (int cx = c0x - span; cx <= c0x + span; cx++) {
            for (int cz = c0z - span; cz <= c0z + span; cz++) {
                BlockPos w = wreckInCell(world, cx, cz);
                if (w == null) continue;
                double d = Math.hypot(w.getX() - from.getX(), w.getZ() - from.getZ());
                if (d < bd) { bd = d; best = w; }
            }
        }
        return best;
    }

    private record Pending(ServerWorld world, BlockPos pos) {}
    private static final java.util.ArrayDeque<Pending> QUEUE = new java.util.ArrayDeque<>();

    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
            if (!world.getRegistryKey().equals(Rafts.OCEAN)) return;
            ChunkPos cp = chunk.getPos();
            int cellX = Math.floorDiv(cp.x, CELL), cellZ = Math.floorDiv(cp.z, CELL);
            BlockPos w = wreckInCell(world, cellX, cellZ);
            if (w == null || (w.getX() >> 4) != cp.x || (w.getZ() >> 4) != cp.z) return;
            if (QUEUE.size() < 64) QUEUE.add(new Pending(world, w));
        });
        // 1 épave / tick MAX, et seulement près d'un joueur : pas d'avalanche de chunks
        Perf.tick("epaves", srv -> {
            Pending p = QUEUE.poll();
            if (p == null) return;
            // proximité HORIZONTALE (voir NearPlayer : la variante 3D ne matchait jamais)
            if (!NearPlayer.within(p.world, p.pos.getX(), p.pos.getZ(), 160)) return;   // trop loin : abandonné (le cascade s'arrête là)
            build(p.world, p.pos);
        });
    }

    private static void build(ServerWorld world, BlockPos c) {
        // l'épave déborde sur les chunks voisins (dx ±5, dz ±4) : sans cette
        // garde, setBlockState force un chargement synchrone de chunk.
        int ccx = c.getX() >> 4, ccz = c.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!world.isChunkLoaded(ccx + dx, ccz + dz)) return;
            }
        }
        // fond marin sous la colonne
        int floor = -9999;
        // PERF : départ au haut de la BANDE DE FOND connue (-10), pas au sommet de
        // la colonne (384) : 448 itérations → ≤ 54. cf. SeaFloorRelief.SCAN_TOP.
        BlockPos.Mutable pm = new BlockPos.Mutable();
        for (int y = Math.min(world.getTopY(net.minecraft.world.Heightmap.Type.MOTION_BLOCKING, c.getX(), c.getZ()),
                SeaFloorRelief.SCAN_TOP); y >= world.getBottomY(); y--) {
            pm.set(c.getX(), y, c.getZ());
            if (!world.getFluidState(pm).isIn(FluidTags.WATER)
                    && world.getBlockState(pm).isSolidBlock(world, pm)) { floor = y; break; }
        }
        if (floor == -9999) return;
        BlockPos base = new BlockPos(c.getX(), floor + 1, c.getZ());
        if (world.getBlockState(base).isSolidBlock(world, base)) return;   // déjà construite
        Random rnd = Random.create(c.asLong());

        // coque brisée : côtes en arc + quille
        var log = Blocks.DARK_OAK_LOG.getDefaultState();
        var logX = log.with(PillarBlock.AXIS, Direction.Axis.X);
        for (int dx = -5; dx <= 5; dx++) {
            world.setBlockState(base.add(dx, 0, 0), logX, 2 | 16);   // quille
        }
        for (int i = -2; i <= 2; i++) {
            int dx = i * 2;
            int h = 4 - Math.abs(i);
            for (int dy = 0; dy <= h; dy++) {
                if (rnd.nextFloat() < 0.85f) {
                    world.setBlockState(base.add(dx, dy, -Math.min(2, dy)), log, 2 | 16);
                    world.setBlockState(base.add(dx, dy, Math.min(2, dy)), log, 2 | 16);
                }
            }
        }
        // planches éparses
        for (int i = 0; i < 12; i++) {
            BlockPos p = base.add(rnd.nextInt(11) - 5, 0, rnd.nextInt(9) - 4);
            if (!world.getBlockState(p).isSolidBlock(world, p)) {
                world.setBlockState(p, Blocks.DARK_OAK_PLANKS.getDefaultState(), 2 | 16);
            }
        }
        // coffre englouti
        BlockPos chest = base.add(0, 1, 0);
        world.setBlockState(chest, Blocks.CHEST.getDefaultState()
                .with(net.minecraft.state.property.Properties.WATERLOGGED, true), 2 | 16);
        if (world.getBlockEntity(chest) instanceof ChestBlockEntity ch) {
            ch.setStack(10, new ItemStack(Items.EMERALD, 5 + rnd.nextInt(8)));
            ch.setStack(12, new ItemStack(Items.IRON_INGOT, 3 + rnd.nextInt(5)));
            ch.setStack(14, new ItemStack(Items.HEART_OF_THE_SEA, rnd.nextFloat() < 0.15f ? 1 : 0));
            ch.setStack(16, new ItemStack(Items.GOLD_INGOT, 2 + rnd.nextInt(4)));
        }
        // gardiens noyés
        for (int i = 0; i < 2 + rnd.nextInt(2); i++) {
            var drowned = net.minecraft.entity.EntityType.DROWNED.create(world);
            if (drowned != null) {
                drowned.refreshPositionAndAngles(base.getX() + rnd.nextInt(7) - 3, base.getY() + 1,
                        base.getZ() + rnd.nextInt(7) - 3, rnd.nextFloat() * 360f, 0);
                drowned.setPersistent();
                world.spawnEntity(drowned);
            }
        }
    }
}
