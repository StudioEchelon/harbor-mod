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
 * Génère une arène de donjon pirate creusée dans la roche, en VINGT GABARITS
 * tirés par seed de run (position + temps monde) — deux ouvertures ne donnent
 * pas la même salle. Les quatre historiques :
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
    public static final String[] LAYOUT_NAMES = {
            "épave", "salle à piliers", "couloirs en croix", "fosse centrale",
            "amphithéâtre", "labyrinthe de corail", "cale renversée", "salle inondée",
            "arène annulaire", "bibliothèque engloutie", "grotte à cristaux", "balcon d'archers",
            "salle des chaînes", "cimetière de coquillages", "geyser central", "canyon",
            "chambre du trésor", "jardin d'anémones", "forge noyée", "puits en spirale"};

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
        final int layout = type == 4 ? 3 : rnd.nextInt(LAYOUT_NAMES.length);   // la Fosse du Kraken est… une fosse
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
            case 4 -> buildAmphitheater(world, center, rnd, dt);
            case 5 -> buildCoralMaze(world, center, rnd, dt);
            case 6 -> buildCapsizedHull(world, center, rnd, dt);
            case 7 -> buildFloodedPlatforms(world, center, rnd, dt);
            case 8 -> buildLavaRing(world, center, rnd, dt);
            case 9 -> buildSunkenLibrary(world, center, rnd, dt);
            case 10 -> buildCrystalCave(world, center, rnd, dt);
            case 11 -> buildArcherBalcony(world, center, rnd, dt);
            case 12 -> buildChainHall(world, center, rnd, dt);
            case 13 -> buildShellGraveyard(world, center, rnd, dt);
            case 14 -> buildCentralGeyser(world, center, rnd, dt);
            case 15 -> buildCanyon(world, center, rnd, dt);
            case 16 -> buildTrappedTreasury(world, center, rnd, dt);
            case 17 -> buildAnemoneGarden(world, center, rnd, dt);
            case 18 -> buildDrownedForge(world, center, rnd, dt);
            case 19 -> buildSpiralWell(world, center, rnd, dt);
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

    // ── gabarit 4 : L'AMPHITHÉÂTRE — gradins concentriques, scène centrale ──
    private static void buildAmphitheater(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // 3 anneaux de gradins qui montent vers les murs (marches d'1 bloc,
        // franchissables par les mobs comme par le joueur — navigation intacte)
        for (int dx = -15; dx <= 15; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                double e = (double) dx * dx / (15 * 15) + (double) dz * dz / (12 * 12);
                int step = e > 0.80 ? 3 : e > 0.58 ? 2 : e > 0.38 ? 1 : 0;
                if (step == 0) continue;
                if (dz >= -1 && dz <= 1 && dx < -4) continue;   // allée ouest → spawn joueur
                for (int dy = 1; dy <= step; dy++) {
                    set(world, center.add(dx, dy, dz), dy == step && rnd.nextFloat() < 0.18f
                            ? dt.accent().getDefaultState() : Blocks.STONE_BRICKS.getDefaultState());
                }
            }
        }
        // scène centrale 5×5 + torchères aux coins
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(world, center.add(dx, 0, dz), dt.accent().getDefaultState());
        int[][] torches = {{-3, -3}, {-3, 3}, {3, -3}, {3, 3}};
        for (int[] tp : torches) {
            set(world, center.add(tp[0], 1, tp[1]), dt.pillar().getDefaultState());
            set(world, center.add(tp[0], 2, tp[1]), Blocks.TORCH.getDefaultState());
        }
        gravelTrap(world, center.add(0, 0, 6));   // piège discret devant la scène
    }

    // ── gabarit 5 : LE LABYRINTHE DE CORAIL — murets, couloirs organiques ──
    private static void buildCoralMaze(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        BlockState[] corals = {Blocks.BRAIN_CORAL_BLOCK.getDefaultState(),
                Blocks.TUBE_CORAL_BLOCK.getDefaultState(), Blocks.FIRE_CORAL_BLOCK.getDefaultState(),
                Blocks.HORN_CORAL_BLOCK.getDefaultState()};
        // segments de murets (hauteur 2) sur une grille lâche — jamais de boucle
        // fermée : chaque segment fait 3-5 blocs avec du vide autour
        for (int i = 0; i < 14; i++) {
            int sx = rnd.nextInt(23) - 11, sz = rnd.nextInt(17) - 8;
            if (Math.abs(sx) < 3 && Math.abs(sz) < 3) continue;         // centre dégagé (coffre)
            if (sz >= -1 && sz <= 1 && sx < -5) continue;                // allée du spawn
            boolean alongX = rnd.nextBoolean();
            int len = 3 + rnd.nextInt(3);
            BlockState coral = corals[rnd.nextInt(corals.length)];
            for (int l = 0; l < len; l++) {
                int dx = alongX ? sx + l : sx, dz = alongX ? sz : sz + l;
                if (dx * dx / 225.0 + dz * dz / 121.0 > 0.75) break;
                for (int dy = 1; dy <= 2; dy++) set(world, center.add(dx, dy, dz), coral);
            }
            if (rnd.nextFloat() < 0.5f) {
                set(world, center.add(sx, 3, sz), Blocks.SEA_LANTERN.getDefaultState());
            }
        }
        gravelTrap(world, center.add(rnd.nextInt(9) - 4, 0, rnd.nextInt(7) - 3));
    }

    // ── gabarit 6 : LA CALE RENVERSÉE — le plafond est une coque de navire ──
    private static void buildCapsizedHull(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // côtes de coque au plafond : arches de planches sombres tous les 3 blocs
        for (int dx = -12; dx <= 12; dx += 3) {
            for (int dz = -10; dz <= 10; dz++) {
                double e = (double) dx * dx / (15 * 15) + (double) dz * dz / (12 * 12);
                int hh = Math.max(4, (int) (10 * (1 - 0.35 * e)));
                set(world, center.add(dx, hh - 1, dz), Blocks.DARK_OAK_PLANKS.getDefaultState());
                if (Math.abs(dz) > 7) {   // la côte redescend le long des murs
                    set(world, center.add(dx, hh - 2, dz), Blocks.DARK_OAK_PLANKS.getDefaultState());
                }
            }
        }
        // mât couché en travers du sol + barils renversés de la cargaison
        BlockState logX = Blocks.STRIPPED_DARK_OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.X);
        for (int dx = -7; dx <= 7; dx++) set(world, center.add(dx, 1, 4), logX);
        for (int i = 0; i < 6; i++) {
            set(world, center.add(rnd.nextInt(17) - 8, 1, rnd.nextInt(9) - 6), Blocks.BARREL.getDefaultState());
        }
        // lanternes pendues à la « quille »
        for (int dx = -9; dx <= 9; dx += 6) {
            set(world, center.add(dx, 8, 0), Blocks.CHAIN.getDefaultState());
            set(world, center.add(dx, 7, 0), Blocks.LANTERN.getDefaultState().with(Properties.HANGING, true));
        }
        gravelTrap(world, center.add(0, 0, -5));
    }

    // ── gabarit 7 : LA SALLE INONDÉE — bassins d'eau, îlots de planches ──
    private static void buildFloodedPlatforms(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // 5 bassins 3×3 peu profonds (l'eau ralentit, ne noie pas) — le reste du
        // sol reste sec : ringSpot garde TOUJOURS des colonnes air/solide valides
        for (int i = 0; i < 5; i++) {
            int px = rnd.nextInt(19) - 9, pz = rnd.nextInt(15) - 7;
            if (pz >= -1 && pz <= 1 && px < -5) continue;   // pas sur l'allée du spawn
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    set(world, center.add(px + dx, 0, pz + dz), Blocks.WATER.getDefaultState());
        }
        // îlots de planches surélevés (+1) reliés visuellement par des dalles au sol
        int[][] isles = {{-6, -5}, {6, -5}, {-6, 5}, {6, 5}, {0, 0}};
        for (int[] is : isles) {
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    set(world, center.add(is[0] + dx, 1, is[1] + dz), Blocks.DARK_OAK_PLANKS.getDefaultState());
            set(world, center.add(is[0], 2, is[1]), Blocks.LANTERN.getDefaultState());
        }
        set(world, center.add(0, 2, 0), Blocks.AIR.getDefaultState());   // îlot central sans lanterne (coffre)
    }

    // ── gabarit 8 : L'ARÈNE ANNULAIRE — tranchée de magma, 4 ponts ──
    private static void buildLavaRing(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // tranchée circulaire (rayon 7-9) creusée d'un bloc, fond en magma —
        // solide : les mobs y marchent (en brûlant) et en ressortent d'un pas
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz * 1.4);
                if (d < 6.5 || d > 8.8) continue;
                if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) continue;   // 4 ponts cardinaux
                set(world, center.add(dx, 0, dz), Blocks.MAGMA_BLOCK.getDefaultState());
            }
        }
        // margelle d'accent le long des ponts + torches
        int[][] bridges = {{8, 0}, {-8, 0}, {0, 7}, {0, -7}};
        for (int[] bp : bridges) {
            set(world, center.add(bp[0], 0, bp[1]), dt.accent().getDefaultState());
            set(world, center.add(bp[0] + (bp[0] == 0 ? 2 : 0), 1, bp[1] + (bp[1] == 0 ? 2 : 0)),
                    Blocks.TORCH.getDefaultState());
        }
        // îlot central : estrade du boss
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(world, center.add(dx, 0, dz), dt.accent().getDefaultState());
        set(world, center.add(0, 1, 0), Blocks.SKELETON_SKULL.getDefaultState()
                .with(SkullBlock.ROTATION, rnd.nextInt(16)));
    }

    // ── gabarit 9 : LA BIBLIOTHÈQUE ENGLOUTIE — rayonnages moisis, toiles ──
    private static void buildSunkenLibrary(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // rangées de rayonnages (hauteur 3) en quinconce, allées de 3 blocs
        for (int row = -2; row <= 2; row++) {
            int dz = row * 4;
            int off = (row % 2 == 0) ? -8 : -4;
            for (int seg = 0; seg < 3; seg++) {
                int sx = off + seg * 7;
                for (int l = 0; l < 4; l++) {
                    int dx = sx + l;
                    if (dx * dx / 225.0 + dz * dz / 121.0 > 0.7) continue;
                    if (dz >= -1 && dz <= 1 && dx < -4) continue;   // allée du spawn
                    for (int dy = 1; dy <= 3; dy++) {
                        set(world, center.add(dx, dy, dz), rnd.nextFloat() < 0.8f
                                ? Blocks.BOOKSHELF.getDefaultState() : Blocks.MOSSY_STONE_BRICKS.getDefaultState());
                    }
                    if (rnd.nextFloat() < 0.25f) set(world, center.add(dx, 4, dz), Blocks.COBWEB.getDefaultState());
                }
            }
        }
        // pupitre central + chandelles d'étude
        set(world, center.add(0, 1, 0), Blocks.LECTERN.getDefaultState());
        set(world, center.add(2, 1, 0), Blocks.LANTERN.getDefaultState());
        set(world, center.add(-2, 1, 0), Blocks.LANTERN.getDefaultState());
        gravelTrap(world, center.add(0, 0, -6));   // le plancher pourri cède
    }

    // ── gabarit 10 : LA GROTTE À CRISTAUX — améthyste, calcite, lueur mauve ──
    private static void buildCrystalCave(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // plaques de calcite au sol + amas de cristaux (colonnes 1-3 + bourgeon)
        for (int i = 0; i < 9; i++) {
            int gx = rnd.nextInt(23) - 11, gz = rnd.nextInt(17) - 8;
            if (Math.abs(gx) < 2 && Math.abs(gz) < 2) continue;
            if (gz >= -1 && gz <= 1 && gx < -5) continue;
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    if (rnd.nextFloat() < 0.7f)
                        set(world, center.add(gx + dx, 0, gz + dz), Blocks.CALCITE.getDefaultState());
            int h = 1 + rnd.nextInt(3);
            for (int dy = 1; dy <= h; dy++)
                set(world, center.add(gx, dy, gz), Blocks.AMETHYST_BLOCK.getDefaultState());
            set(world, center.add(gx, h + 1, gz), Blocks.AMETHYST_CLUSTER.getDefaultState());
        }
        // géode plafonnière : cristaux qui pendent au centre
        for (int i = 0; i < 4; i++) {
            int dx = rnd.nextInt(7) - 3, dz = rnd.nextInt(7) - 3;
            set(world, center.add(dx, 8, dz), Blocks.AMETHYST_BLOCK.getDefaultState());
            set(world, center.add(dx, 7, dz), Blocks.AMETHYST_CLUSTER.getDefaultState()
                    .with(Properties.FACING, Direction.DOWN));
        }
        gravelTrap(world, center.add(4, 0, 0));
    }

    // ── gabarit 11 : LE BALCON D'ARCHERS — mezzanine nord, salle basse ──
    private static void buildArcherBalcony(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // mezzanine à +4 le long du mur nord (dz -12..-8) + garde-corps
        for (int dx = -11; dx <= 11; dx++) {
            for (int dz = -12; dz <= -8; dz++) {
                if (dx * dx / 225.0 + dz * dz / 121.0 > 0.9) continue;
                set(world, center.add(dx, 4, dz), Blocks.DARK_OAK_PLANKS.getDefaultState());
            }
            if (dx * dx / 225.0 + 64 / 121.0 <= 0.9) {
                set(world, center.add(dx, 5, -8), Blocks.DARK_OAK_FENCE.getDefaultState());
            }
        }
        // 2 escaliers d'accès (blocs pleins en marches — mobs ET joueur montent)
        for (int s = 0; s < 4; s++) {
            for (int dy = 1; dy <= s; dy++) {
                set(world, center.add(-9 + s, dy, -7), Blocks.STONE_BRICKS.getDefaultState());
                set(world, center.add(9 - s, dy, -7), Blocks.STONE_BRICKS.getDefaultState());
            }
        }
        // piliers porteurs sous la mezzanine + lanternes de balcon
        for (int dx = -8; dx <= 8; dx += 4) {
            for (int dy = 1; dy <= 3; dy++)
                set(world, center.add(dx, dy, -10), dt.pillar().getDefaultState());
            set(world, center.add(dx, 5, -10), Blocks.LANTERN.getDefaultState());
        }
        gravelTrap(world, center.add(0, 0, 4));
    }

    // ── gabarit 12 : LA SALLE DES CHAÎNES — colonnes de barreaux, geôle ──
    private static void buildChainHall(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // grille lâche de colonnes : barreaux de fer sol-plafond, chaînes pendantes
        for (int dx = -9; dx <= 9; dx += 3) {
            for (int dz = -8; dz <= 8; dz += 4) {
                if (rnd.nextFloat() < 0.35f) continue;              // trouées irrégulières
                if (Math.abs(dx) < 2 && Math.abs(dz) < 2) continue; // centre libre
                if (dz >= -1 && dz <= 1 && dx < -4) continue;       // allée du spawn
                double e = (double) dx * dx / (225) + (double) dz * dz / (121);
                int hh = Math.max(4, (int) (10 * (1 - 0.35 * e)));
                boolean bars = rnd.nextBoolean();
                for (int dy = 1; dy < hh; dy++) {
                    set(world, center.add(dx, dy, dz), bars
                            ? Blocks.IRON_BARS.getDefaultState() : Blocks.CHAIN.getDefaultState());
                }
            }
        }
        // cage centrale ouverte : 4 poteaux d'accent, crâne du prisonnier
        int[][] cage = {{2, 2}, {2, -2}, {-2, 2}, {-2, -2}};
        for (int[] cp : cage) {
            for (int dy = 1; dy <= 3; dy++) set(world, center.add(cp[0], dy, cp[1]), dt.pillar().getDefaultState());
            set(world, center.add(cp[0], 4, cp[1]), Blocks.SOUL_LANTERN.getDefaultState());
        }
        set(world, center.add(0, 1, 0), Blocks.SKELETON_SKULL.getDefaultState()
                .with(SkullBlock.ROTATION, rnd.nextInt(16)));
    }

    // ── gabarit 13 : LE CIMETIÈRE DE COQUILLAGES — tumulus d'os et de sable ──
    private static void buildShellGraveyard(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // tumulus : monticules de sable coiffés d'os, stèles de crânes
        for (int i = 0; i < 8; i++) {
            int gx = rnd.nextInt(21) - 10, gz = rnd.nextInt(15) - 7;
            if (Math.abs(gx) < 3 && Math.abs(gz) < 3) continue;
            if (gz >= -1 && gz <= 1 && gx < -5) continue;
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    set(world, center.add(gx + dx, 0, gz + dz), Blocks.SAND.getDefaultState());
            set(world, center.add(gx, 1, gz), Blocks.BONE_BLOCK.getDefaultState());
            set(world, center.add(gx, 2, gz), Blocks.SKELETON_SKULL.getDefaultState()
                    .with(SkullBlock.ROTATION, rnd.nextInt(16)));
            if (rnd.nextFloat() < 0.5f) {
                set(world, center.add(gx + 1, 1, gz), Blocks.DEAD_BRAIN_CORAL_BLOCK.getDefaultState());
            }
        }
        // allée centrale d'os vers l'est + feux d'âme funéraires
        for (int dx = -3; dx <= 8; dx += 1) {
            set(world, center.add(dx, 0, 0), Blocks.BONE_BLOCK.getDefaultState()
                    .with(PillarBlock.AXIS, Direction.Axis.X));
        }
        set(world, center.add(8, 1, 2), Blocks.SOUL_CAMPFIRE.getDefaultState());
        set(world, center.add(8, 1, -2), Blocks.SOUL_CAMPFIRE.getDefaultState());
        gravelTrap(world, center.add(5, 0, 0));   // une tombe s'effondre sous les pas
    }

    // ── gabarit 14 : LE GEYSER CENTRAL — colonne de magma, rayons brûlants ──
    private static void buildCentralGeyser(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // cœur : croix de magma 3×3 + colonne courte qui fume (feu d'âme au sommet)
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                set(world, center.add(dx, 0, dz), Blocks.MAGMA_BLOCK.getDefaultState());
        for (int dy = 1; dy <= 2; dy++) set(world, center.add(0, dy, 0), Blocks.MAGMA_BLOCK.getDefaultState());
        set(world, center.add(0, 3, 0), Blocks.SOUL_CAMPFIRE.getDefaultState());
        // 6 rayons de magma qui partent du centre (à traverser d'un saut)
        for (int k = 0; k < 6; k++) {
            double a = Math.PI * 2 * k / 6 + 0.3;
            for (int rr = 3; rr <= 9; rr += 2) {
                int dx = (int) Math.round(Math.cos(a) * rr);
                int dz = (int) Math.round(Math.sin(a) * rr * 0.8);
                set(world, center.add(dx, 0, dz), Blocks.MAGMA_BLOCK.getDefaultState());
            }
        }
        // 4 refuges d'accent aux diagonales (zones sûres lisibles)
        int[][] safe = {{7, 5}, {7, -5}, {-7, 5}, {-7, -5}};
        for (int[] sp : safe) {
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    set(world, center.add(sp[0] + dx, 0, sp[1] + dz), dt.accent().getDefaultState());
            set(world, center.add(sp[0], 1, sp[1]), Blocks.TORCH.getDefaultState());
        }
    }

    // ── gabarit 15 : LE CANYON — deux crêtes rocheuses, défilé en S ──
    private static void buildCanyon(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // deux crêtes (hauteur 4) au nord et au sud d'un défilé sinueux est-ouest ;
        // le défilé garde ~5 blocs de large — spawns et navigation assurés
        for (int dx = -14; dx <= 14; dx++) {
            int wave = (int) Math.round(Math.sin(dx * 0.35) * 3);   // le S du défilé
            for (int dz = -11; dz <= 11; dz++) {
                if (dx * dx / 225.0 + dz * dz / 121.0 > 0.72) continue;
                if (dz >= wave - 3 && dz <= wave + 3) continue;      // le passage
                if (dx >= -12 && dx <= -8 && dz >= -2 && dz <= 2) continue;  // débouché du spawn
                int h = 3 + (Math.abs(dz - wave) > 5 ? 1 : 0);
                for (int dy = 1; dy <= h; dy++) {
                    set(world, center.add(dx, dy, dz), wallMix(rnd));
                }
                if (rnd.nextFloat() < 0.06f) {
                    set(world, center.add(dx, h + 1, dz), Blocks.LANTERN.getDefaultState());
                }
            }
        }
        // éboulis traîtres dans le passage
        gravelTrap(world, center.add(3, 0, (int) Math.round(Math.sin(3 * 0.35) * 3)));
        gravelTrap(world, center.add(-4, 0, (int) Math.round(Math.sin(-4 * 0.35) * 3)));
    }

    // ── gabarit 16 : LA CHAMBRE DU TRÉSOR — l'or au centre, le sol ment ──
    private static void buildTrappedTreasury(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // estrade du trésor : tas d'or spectaculaire + coffre appâté
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(world, center.add(dx, 0, dz), dt.accent().getDefaultState());
        set(world, center.add(0, 1, 0), Blocks.GOLD_BLOCK.getDefaultState());
        set(world, center.add(1, 1, 1), Blocks.RAW_GOLD_BLOCK.getDefaultState());
        set(world, center.add(0, 2, 0), Blocks.GOLD_BLOCK.getDefaultState());
        BlockPos bait = center.add(-1, 1, -1);
        set(world, bait, Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST));
        if (world.getBlockEntity(bait) instanceof ChestBlockEntity chest) {
            chest.setStack(13, new ItemStack(Items.GOLD_INGOT, 4 + rnd.nextInt(5)));
            chest.setStack(11, new ItemStack(Items.EMERALD, 3 + rnd.nextInt(4)));
        }
        // CEINTURE PIÉGÉE : anneau de plaques de gravier dormantes autour de
        // l'estrade — s'approcher de l'or sans regarder où l'on marche se paie
        for (int k = 0; k < 10; k++) {
            double a = Math.PI * 2 * k / 10;
            gravelTrap(world, center.add((int) Math.round(Math.cos(a) * 5),
                    0, (int) Math.round(Math.sin(a) * 4)));
        }
        // 4 braseros d'angle pour lire la ceinture
        int[][] fires = {{6, 5}, {6, -5}, {-6, 5}, {-6, -5}};
        for (int[] fp : fires) {
            set(world, center.add(fp[0], 1, fp[1]), dt.pillar().getDefaultState());
            set(world, center.add(fp[0], 2, fp[1]), Blocks.CAMPFIRE.getDefaultState());
        }
    }

    // ── gabarit 17 : LE JARDIN D'ANÉMONES — parterres toxiques, roses wither ──
    private static void buildAnemoneGarden(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // parterres surélevés de terre : coraux « anémones » + ROSES WITHER
        // (toucher une anémone flétrit — le poison du jardin, aucun script)
        for (int i = 0; i < 7; i++) {
            int gx = rnd.nextInt(21) - 10, gz = rnd.nextInt(15) - 7;
            if (Math.abs(gx) < 3 && Math.abs(gz) < 3) continue;
            if (gz >= -1 && gz <= 1 && gx < -5) continue;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    set(world, center.add(gx + dx, 0, gz + dz), Blocks.COARSE_DIRT.getDefaultState());
                    float roll = rnd.nextFloat();
                    if (roll < 0.30f) {
                        set(world, center.add(gx + dx, 1, gz + dz), Blocks.WITHER_ROSE.getDefaultState());
                    } else if (roll < 0.55f) {
                        set(world, center.add(gx + dx, 1, gz + dz), Blocks.BRAIN_CORAL_BLOCK.getDefaultState());
                    }
                }
            }
            set(world, center.add(gx, 3, gz), Blocks.SEA_LANTERN.getDefaultState());
        }
        // sentier sûr d'accent en croix (la lecture du danger : rester dessus)
        for (int d = -8; d <= 8; d++) {
            set(world, center.add(d, 0, 0), dt.accent().getDefaultState());
            if (Math.abs(d) <= 6) set(world, center.add(0, 0, d), dt.accent().getDefaultState());
        }
    }

    // ── gabarit 18 : LA FORGE NOYÉE — enclumes, fourneaux, bassin de trempe ──
    private static void buildDrownedForge(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // batterie de fourneaux le long d'un muret est + enclumes éparses
        for (int dz = -5; dz <= 5; dz += 2) {
            set(world, center.add(10, 1, dz), Blocks.BLAST_FURNACE.getDefaultState()
                    .with(Properties.HORIZONTAL_FACING, Direction.WEST));
            set(world, center.add(10, 2, dz), Blocks.STONE_BRICKS.getDefaultState());
        }
        for (int i = 0; i < 4; i++) {
            set(world, center.add(rnd.nextInt(13) - 6, 1, rnd.nextInt(9) - 4), Blocks.ANVIL.getDefaultState());
        }
        // bassin de trempe : eau au nord, foyer de magma au sud — le contraste
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -8; dz <= -6; dz++) set(world, center.add(dx, 0, dz), Blocks.WATER.getDefaultState());
            for (int dz = 6; dz <= 8; dz++) set(world, center.add(dx, 0, dz), Blocks.MAGMA_BLOCK.getDefaultState());
        }
        // cheminée centrale : pilier + chaînes + lanternes de forge
        for (int dy = 1; dy <= 6; dy++) set(world, center.add(4, dy, 0), dt.pillar().getDefaultState());
        set(world, center.add(4, 7, 0), Blocks.CHAIN.getDefaultState());
        set(world, center.add(3, 1, 0), Blocks.CAMPFIRE.getDefaultState());
        set(world, center.add(5, 1, 0), Blocks.LANTERN.getDefaultState());
        gravelTrap(world, center.add(-5, 0, 3));   // le plancher de la forge cède
    }

    // ── gabarit 19 : LE PUITS EN SPIRALE — marches qui vrillent vers le fond ──
    private static void buildSpiralWell(ServerWorld world, BlockPos center, Random rnd, DungeonTypes.DType dt) {
        // fosse circulaire (rayon 5, profondeur 3) au fond de magma affleurant
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                if (dx * dx + dz * dz > 27) continue;
                for (int dy = 0; dy >= -2; dy--) set(world, center.add(dx, dy, dz), Blocks.AIR.getDefaultState());
                set(world, center.add(dx, -3, dz), rnd.nextFloat() < 0.3f
                        ? Blocks.MAGMA_BLOCK.getDefaultState() : Blocks.COBBLESTONE.getDefaultState());
            }
        }
        // marches en spirale collées à la paroi : on descend (et remonte) à pied
        for (int k = 0; k < 16; k++) {
            double a = Math.PI * 2 * k / 10.0;
            int dx = (int) Math.round(Math.cos(a) * 4.5);
            int dz = (int) Math.round(Math.sin(a) * 4.5);
            int dy = -3 + (k * 3) / 16 + 1;   // -2 → 0 en un tour et demi
            set(world, center.add(dx, dy, dz), Blocks.STONE_BRICKS.getDefaultState());
        }
        // margelle du puits : anneau d'accent + 4 torches, pilier-repère central
        for (int k = 0; k < 12; k++) {
            double a = Math.PI * 2 * k / 12;
            BlockPos rim = center.add((int) Math.round(Math.cos(a) * 6), 0, (int) Math.round(Math.sin(a) * 6));
            set(world, rim, dt.accent().getDefaultState());
            if (k % 3 == 0) set(world, rim.up(), Blocks.TORCH.getDefaultState());
        }
        for (int dy = -2; dy <= 3; dy++) set(world, center.add(0, dy, 0), dt.pillar().getDefaultState());
        set(world, center.add(0, 4, 0), Blocks.LANTERN.getDefaultState());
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
