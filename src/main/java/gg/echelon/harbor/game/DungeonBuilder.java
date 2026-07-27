package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.SkullBlock;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

/**
 * Génère une arène de donjon pirate creusée dans la roche, en QUATRE GABARITS
 * tirés par seed de run (position + temps monde) — deux ouvertures ne donnent
 * pas la même salle :
 * <ul>
 *   <li><b>0 — L'ÉPAVE</b> : lagon, mât penché, voile déchirée, coque brisée,
 *       tas d'or et coffre (la salle historique) ;</li>
 *   <li><b>1 — LA SALLE À PILIERS</b> : 8 colonnes en cercle, dais central en
 *       bloc d'accent, plaques de gravier piégées sur poche de magma ;</li>
 *   <li><b>2 — LES COULOIRS EN CROIX</b> : 4 alcôves scellées aux points
 *       cardinaux (baril de butin au fond, torche, sol piégé à l'entrée) ;</li>
 *   <li><b>3 — LA FOSSE CENTRALE</b> : fosse de magma au centre, pont de
 *       gravier flottant (posé sans update : il s'effondre à la première
 *       explosion), torches de rebord. La Fosse du Kraken tire toujours
 *       ce gabarit.</li>
 * </ul>
 * Retourne le point d'apparition du joueur.
 */
public final class DungeonBuilder {

    /** noms des gabarits — logs et debug uniquement. */
    public static final String[] LAYOUT_NAMES = {"épave", "salle à piliers", "couloirs en croix", "fosse centrale"};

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
     * Effet de bord ASSUMÉ par le gabarit « fosse » : le gravier posé au-dessus
     * du vide ne tombe pas tant que rien ne le réveille — pont piégé gratuit.
     */
    private static void set(ServerWorld world, BlockPos pos, net.minecraft.block.BlockState state) {
        world.setBlockState(pos, state, 2 | 16);
    }

    public static BlockPos buildPirate(ServerWorld world, BlockPos center) {
        return buildPirate(world, center, 0);
    }

    public static BlockPos buildPirate(ServerWorld world, BlockPos center, int type) {
        var dt = DungeonTypes.ALL[type];
        // SEED DE RUN : position ⊕ temps monde. Les portails construisent une
        // fois (salle stable), les cartes de donjon reconstruisent à chaque
        // usage → gabarit et déco changent d'une run à l'autre.
        Random rnd = Random.create(center.asLong() * 31L + world.getTime());
        final int layout = type == 4 ? 3 : rnd.nextInt(4);   // la Fosse du Kraken est… une fosse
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
                boolean lagoon = layout == 0 && e > 0.42 && e < 0.88 && dz < -5;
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

        // ── gabarit tiré au seed
        switch (layout) {
            case 0 -> buildWreck(world, center, rnd, dt);
            case 1 -> buildPillarHall(world, center, rnd, dt);
            case 2 -> buildCrossCorridors(world, center, rnd, dt, RX, RZ);
            case 3 -> buildCentralPit(world, center, rnd, dt);
        }

        // ── déco éparse commune : barils, crânes, toiles, chaînes+lanternes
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

        // point d'apparition : centre ouest, face à la salle
        BlockPos spawn = center.add(-11, 1, 0);
        set(world, spawn.down(), Blocks.DARK_OAK_PLANKS.getDefaultState());
        set(world, spawn, Blocks.AIR.getDefaultState());
        set(world, spawn.up(), Blocks.AIR.getDefaultState());
        return spawn;
    }

    // ── gabarit 0 : L'ÉPAVE (la salle historique) ─────────────────────
    private static void buildWreck(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // piliers de soutien + lanternes
        int[][] pillars = {{-9, -5}, {-9, 5}, {9, -5}, {9, 5}, {0, 8}};
        for (int[] pp : pillars) {
            for (int dy = 1; dy <= 6; dy++) {
                set(world, center.add(pp[0], dy, pp[1]), dt.pillar().getDefaultState());
            }
            set(world, center.add(pp[0], 7, pp[1]), Blocks.DARK_OAK_FENCE.getDefaultState());
            set(world, center.add(pp[0] + 1, 1, pp[1]), Blocks.LANTERN.getDefaultState());
        }

        // ÉPAVE côté est : mât penché, vergue, voile déchirée, coque brisée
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

        // trésor : petit tas d'or + coffre à butin près de l'épave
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
    }

    // ── gabarit 1 : LA SALLE À PILIERS ────────────────────────────────
    private static void buildPillarHall(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        for (int k = 0; k < 8; k++) {
            double a = Math.PI * 2 * k / 8;
            int px = (int) Math.round(Math.cos(a) * 10);
            int pz = (int) Math.round(Math.sin(a) * 8);
            for (int dy = 1; dy <= 6; dy++) {
                set(world, center.add(px, dy, pz), dt.pillar().getDefaultState());
            }
            set(world, center.add(px, 7, pz), Blocks.DARK_OAK_FENCE.getDefaultState());
            if (k % 2 == 0) {
                set(world, center.add(px + (px > 0 ? -1 : 1), 1, pz), Blocks.LANTERN.getDefaultState());
            }
        }
        // dais central 5×5 en bloc d'accent — l'estrade du Capitaine
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, center.add(dx, 0, dz), dt.accent().getDefaultState());
            }
        }
        set(world, center.add(0, 1, 0), Blocks.SKELETON_SKULL.getDefaultState()
                .with(SkullBlock.ROTATION, rnd.nextInt(16)));

        // pièges : plaques de gravier sur poche de magma (tombent au premier
        // update — flèche, explosion de baril… — et découvrent la lave-piège)
        for (int i = 0; i < 4; i++) {
            int dx = rnd.nextInt(15) - 7, dz = rnd.nextInt(11) - 5;
            if (Math.abs(dx) <= 3 && Math.abs(dz) <= 3) continue;   // pas sur le dais
            gravelTrap(world, center.add(dx, 0, dz));
        }
    }

    // ── gabarit 2 : LES COULOIRS EN CROIX ─────────────────────────────
    private static void buildCrossCorridors(ServerWorld world, BlockPos center, Random rnd,
                                            DungeonTypes.DType dt, int RX, int RZ) {
        int[][] dirs = {{1, 0, RX}, {-1, 0, RX}, {0, 1, RZ}, {0, -1, RZ}};
        for (int[] d : dirs) {
            int start = d[2] - 2, end = d[2] + 5;
            for (int l = start; l <= end; l++) {
                for (int w = -2; w <= 2; w++) {
                    for (int dy = 0; dy <= 4; dy++) {
                        int dx = d[0] != 0 ? d[0] * l : w;
                        int dz = d[1] != 0 ? d[1] * l : w;
                        BlockPos p = center.add(dx, dy, dz);
                        boolean shell = w == -2 || w == 2 || dy == 4 || l == end;
                        if (dy == 0) {
                            set(world, p, shell || l == end ? Blocks.STONE_BRICKS.getDefaultState()
                                    : rnd.nextFloat() < 0.3f ? dt.accent().getDefaultState()
                                    : Blocks.DARK_OAK_PLANKS.getDefaultState());
                        } else if (shell) {
                            set(world, p, wallMix(rnd));
                        } else {
                            set(world, p, Blocks.AIR.getDefaultState());
                        }
                    }
                }
            }
            // alcôve du fond : torche + baril de butin (petite récompense d'exploration)
            set(world, center.add(d[0] * (end - 1), 1, d[1] * (end - 1)), Blocks.TORCH.getDefaultState());
            BlockPos barrel = center.add(d[0] * (end - 2), 1, d[1] * (end - 2));
            set(world, barrel, Blocks.BARREL.getDefaultState());
            if (world.getBlockEntity(barrel) instanceof BarrelBlockEntity be) {
                be.setStack(4, new ItemStack(Items.EMERALD, 2 + rnd.nextInt(4)));
                be.setStack(13, new ItemStack(rnd.nextBoolean() ? Items.GOLDEN_CARROT : Items.COOKED_COD,
                        3 + rnd.nextInt(4)));
                if (rnd.nextFloat() < 0.3f) be.setStack(22, new ItemStack(Items.GOLD_INGOT, 2 + rnd.nextInt(3)));
            }
            // sol piégé à l'entrée du couloir
            gravelTrap(world, center.add(d[0] * (start + 1), 0, d[1] * (start + 1)));
        }
    }

    // ── gabarit 3 : LA FOSSE CENTRALE ─────────────────────────────────
    private static void buildCentralPit(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                int r2 = dx * dx + dz * dz;
                if (r2 > 26) continue;
                set(world, center.add(dx, 0, dz), Blocks.AIR.getDefaultState());
                set(world, center.add(dx, -1, dz), Blocks.AIR.getDefaultState());
                // fond : geysers de magma qui affleurent au milieu du cobble
                set(world, center.add(dx, -2, dz), rnd.nextFloat() < 0.4f
                        ? Blocks.MAGMA_BLOCK.getDefaultState()
                        : Blocks.COBBLESTONE.getDefaultState());
            }
        }
        // pont de gravier flottant (flag sans update : tient jusqu'à la
        // première explosion / flèche à côté — puis s'effondre dans la fosse)
        for (int dx = -5; dx <= 5; dx++) {
            set(world, center.add(dx, 0, 0), Blocks.GRAVEL.getDefaultState());
        }
        // rebord lisible : torches aux quatre points + margelle d'accent
        int[][] rim = {{6, 0}, {-6, 0}, {0, 6}, {0, -6}};
        for (int[] rp : rim) {
            set(world, center.add(rp[0], 0, rp[1]), dt.accent().getDefaultState());
            set(world, center.add(rp[0], 1, rp[1]), Blocks.TORCH.getDefaultState());
        }
        // 4 colonnes courtes en coin de fosse
        int[][] posts = {{5, 5}, {5, -5}, {-5, 5}, {-5, -5}};
        for (int[] pp : posts) {
            for (int dy = 1; dy <= 3; dy++) {
                set(world, center.add(pp[0], dy, pp[1]), dt.pillar().getDefaultState());
            }
            set(world, center.add(pp[0], 4, pp[1]), Blocks.LANTERN.getDefaultState());
        }
    }

    /** plaque de gravier « sol qui s'effondre » : gravier en surface, poche
     *  d'air, magma au fond. Posée sans update → dort jusqu'au premier réveil. */
    private static void gravelTrap(ServerWorld world, BlockPos floor) {
        set(world, floor, Blocks.GRAVEL.getDefaultState());
        set(world, floor.down(), Blocks.AIR.getDefaultState());
        set(world, floor.down(2), Blocks.MAGMA_BLOCK.getDefaultState());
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
