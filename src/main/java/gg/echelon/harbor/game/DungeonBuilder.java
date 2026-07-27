package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.SkullBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

/**
 * Génère une arène de donjon pirate creusée dans la roche : caverne en dôme,
 * lagon, épave (mât, voile déchirée, coque brisée), piliers, trésor, lanternes,
 * barils de poudre pré-posés. Retourne le point d'apparition du joueur.
 */
public final class DungeonBuilder {

    private DungeonBuilder() {}

    /**
     * PERF — pose sans mise à jour des voisins.
     *
     * <p>L'arène fait <b>~13 000 {@code setBlockState}</b> (ellipse RX 17 × RZ 14
     * × 14 niveaux) posés SYNCHRONEMENT sur un seul tick, à l'entrée du donjon.
     * Tous utilisaient les flags par défaut ({@code NOTIFY_ALL} = 3) : chaque
     * pose déclenchait une mise à jour de forme des 6 voisins + les observers +
     * un recalcul de support — soit ~80 000 updates en cascade sur des blocs qui
     * sont de toute façon tous réécrits juste après. Freeze franc de plusieurs
     * centaines de ms à chaque entrée.
     *
     * <p>{@code 2 | 16} = prévenir les clients, sans updates de voisins ni drops —
     * exactement ce que font déjà {@link BuildTool} et les files de worldgen.
     */
    private static void set(ServerWorld world, BlockPos pos, net.minecraft.block.BlockState state) {
        world.setBlockState(pos, state, 2 | 16);
    }

    public static BlockPos buildPirate(ServerWorld world, BlockPos center) {
        return buildPirate(world, center, 0);
    }

    public static BlockPos buildPirate(ServerWorld world, BlockPos center, int type) {
        var dt = DungeonTypes.ALL[type];
        Random rnd = world.getRandom();
        int RX = 17, RZ = 14, H = 10;

        // ── coquille + creusage : dôme elliptique étanche
        // Sous-bloc le plus coûteux du mod côté « action joueur » : ~13 000 poses
        // sur un seul tick. Mesuré à part pour pouvoir le suivre dans /harbor perf.
        BlockPos.Mutable m = new BlockPos.Mutable();
        Perf.time("donjon-carve", () -> {
        for (int dx = -RX - 1; dx <= RX + 1; dx++) {
            for (int dz = -RZ - 1; dz <= RZ + 1; dz++) {
                double e = (double) dx * dx / (RX * RX) + (double) dz * dz / (RZ * RZ);
                if (e > 1.25) continue;
                int hh = Math.max(4, (int) (H * (1 - 0.35 * e)));
                boolean lagoon = e > 0.42 && e < 0.88 && dz < -5;
                for (int dy = -2; dy <= H + 1; dy++) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    if (dy <= -1) {
                        set(world, m, lagoon && dy == -1 ? Blocks.SAND.getDefaultState()
                                : Blocks.COBBLESTONE.getDefaultState());
                    } else if (dy == 0) {
                        set(world, m, lagoon ? Blocks.WATER.getDefaultState()
                                : rnd.nextFloat() < 0.22f ? dt.accent().getDefaultState() : floorMix(rnd));
                    } else if (e > 0.94 || dy >= hh) {
                        set(world, m, rnd.nextFloat() < 0.045f
                                ? gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE.getDefaultState()
                                : wallMix(rnd));
                    } else {
                        set(world, m, Blocks.AIR.getDefaultState());
                    }
                }
            }
        }
        });

        // ── piliers de soutien en chêne noir + lanternes
        int[][] pillars = {{-9, -5}, {-9, 5}, {9, -5}, {9, 5}, {0, 8}};
        for (int[] pp : pillars) {
            for (int dy = 1; dy <= 6; dy++) {
                set(world, center.add(pp[0], dy, pp[1]), dt.pillar().getDefaultState());
            }
            set(world, center.add(pp[0], 7, pp[1]), Blocks.DARK_OAK_FENCE.getDefaultState());
            set(world, center.add(pp[0] + 1, 1, pp[1]),
                    Blocks.LANTERN.getDefaultState());
        }

        // ── ÉPAVE côté est : mât penché, vergue, voile déchirée, coque brisée
        int mx = 9, mz = 0;
        for (int dy = 1; dy <= 8; dy++) {
            set(world, center.add(mx, dy, mz), Blocks.STRIPPED_DARK_OAK_LOG.getDefaultState());
        }
        BlockState beamX = Blocks.STRIPPED_DARK_OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.X);
        for (int dx = mx - 3; dx <= mx + 3; dx++) {
            set(world, center.add(dx, 7, mz), beamX);
        }
        for (int dx = mx - 3; dx <= mx + 3; dx++) {         // voile déchirée qui pend
            int drop = 2 + rnd.nextInt(4);
            for (int dy = 6; dy > 6 - drop; dy--) {
                if (rnd.nextFloat() < 0.85f) {
                    set(world, center.add(dx, dy, mz + 1), Blocks.WHITE_WOOL.getDefaultState());
                }
            }
        }
        for (int dz = -6; dz <= 6; dz++) {                  // côtes de coque brisées
            int hx = 13 + rnd.nextInt(2);
            int hgt = Math.max(1, 4 - Math.abs(dz) / 2 + rnd.nextInt(2) - 1);
            for (int dy = 1; dy <= hgt; dy++) {
                set(world, center.add(hx, dy, dz), rnd.nextFloat() < 0.75f
                        ? Blocks.DARK_OAK_PLANKS.getDefaultState()
                        : Blocks.DARK_OAK_FENCE.getDefaultState());
            }
        }

        // ── trésor : petit tas d'or + coffre à butin près de l'épave
        set(world, center.add(11, 1, 3), Blocks.GOLD_BLOCK.getDefaultState());
        set(world, center.add(12, 1, 4), Blocks.RAW_GOLD_BLOCK.getDefaultState());
        set(world, center.add(11, 2, 4), Blocks.GOLD_BLOCK.getDefaultState());
        BlockPos chestPos = center.add(12, 1, 2);
        set(world, chestPos, Blocks.CHEST.getDefaultState()
                .with(Properties.HORIZONTAL_FACING, Direction.WEST));
        if (world.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
            chest.setStack(11, new ItemStack(Items.EMERALD, 4 + rnd.nextInt(6)));
            chest.setStack(13, new ItemStack(Items.GUNPOWDER, 6 + rnd.nextInt(8)));
            chest.setStack(15, new ItemStack(Items.GOLDEN_APPLE, 1));
        }

        // ── déco éparse : barils, crânes, toiles, chaînes+lanternes au plafond
        for (int i = 0; i < 26; i++) {
            int dx = rnd.nextInt(RX * 2 - 4) - (RX - 2);
            int dz = rnd.nextInt(RZ * 2 - 4) - (RZ - 2);
            double e = (double) dx * dx / (RX * RX) + (double) dz * dz / (RZ * RZ);
            if (e > 0.78) continue;
            BlockPos fp = center.add(dx, 1, dz);
            if (!world.getBlockState(fp).isAir() || !world.getBlockState(fp.down()).isSolidBlock(world, fp.down()))
                continue;
            float roll = rnd.nextFloat();
            if (roll < 0.30f) {
                set(world, fp, Blocks.BARREL.getDefaultState());
            } else if (roll < 0.45f) {
                set(world, fp, Blocks.SKELETON_SKULL.getDefaultState()
                        .with(SkullBlock.ROTATION, rnd.nextInt(16)));
            } else if (roll < 0.62f) {
                set(world, fp, Blocks.COBWEB.getDefaultState());
            } else if (roll < 0.75f) {
                set(world, fp, Blocks.MOSS_CARPET.getDefaultState());
            } else {
                // lanterne suspendue au plafond au-dessus de ce point
                int hh = Math.max(4, (int) (H * (1 - 0.35 * e)));
                set(world, center.add(dx, hh - 1, dz), Blocks.CHAIN.getDefaultState());
                set(world, center.add(dx, hh - 2, dz), Blocks.SOUL_LANTERN.getDefaultState()
                        .with(Properties.HANGING, true));
            }
        }

        // ── barils de poudre pré-posés (en plus de ceux des salves)
        int placed = 0;
        for (int tries = 0; tries < 30 && placed < 4; tries++) {
            int dx = rnd.nextInt(RX * 2 - 6) - (RX - 3);
            int dz = rnd.nextInt(RZ * 2 - 6) - (RZ - 3);
            BlockPos fp = center.add(dx, 1, dz);
            if (world.getBlockState(fp).isAir()
                    && world.getBlockState(fp.down()).isSolidBlock(world, fp.down())) {
                set(world, fp, HarborBlocks.EXPLOSIVE_BARREL.getDefaultState());
                placed++;
            }
        }

        // point d'apparition : centre ouest, face à l'épave
        BlockPos spawn = center.add(-11, 1, 0);
        set(world, spawn.down(), Blocks.DARK_OAK_PLANKS.getDefaultState());
        set(world, spawn, Blocks.AIR.getDefaultState());
        set(world, spawn.up(), Blocks.AIR.getDefaultState());
        return spawn;
    }

    private static BlockState floorMix(Random rnd) {
        float r = rnd.nextFloat();
        return r < 0.34f ? Blocks.MOSSY_COBBLESTONE.getDefaultState()
                : r < 0.60f ? Blocks.COBBLESTONE.getDefaultState()
                : r < 0.78f ? Blocks.STONE.getDefaultState()
                : r < 0.90f ? Blocks.COARSE_DIRT.getDefaultState()
                : Blocks.GRAVEL.getDefaultState();
    }

    private static BlockState wallMix(Random rnd) {
        float r = rnd.nextFloat();
        return r < 0.30f ? Blocks.STONE_BRICKS.getDefaultState()
                : r < 0.55f ? Blocks.MOSSY_STONE_BRICKS.getDefaultState()
                : r < 0.72f ? Blocks.CRACKED_STONE_BRICKS.getDefaultState()
                : r < 0.88f ? Blocks.COBBLESTONE.getDefaultState()
                : Blocks.MOSSY_COBBLESTONE.getDefaultState();
    }
}
