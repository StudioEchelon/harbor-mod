package gg.echelon.harbor.game;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;

/**
 * LES 10 DONJONS PIRATES — chacun a sa mécanique signature, loin du
 * roguelike : des salles à histoires. Le type est fixé à la création du
 * portail et colore l'arène, les mobs et les règles.
 */
public final class DungeonTypes {

    public record DType(String name, String slogan, EntityType<?>[] mobs,
                        int extraWaves, float rewardMult, Block accent, Block pillar) {}

    public static final DType[] ALL = {
            new DType("LA CALE INONDÉE", "L'eau monte — finis avant de couler !",
                    new EntityType[]{EntityType.DROWNED, EntityType.ZOMBIE},
                    0, 1.0f, Blocks.PRISMARINE, Blocks.DARK_OAK_LOG),
            new DType("LE FORT DE POUDRE", "Chaque mort explose. Recule.",
                    new EntityType[]{EntityType.HUSK, EntityType.ZOMBIE, gg.echelon.harbor.Harbor.SEA_CREEPER},
                    0, 1.2f, Blocks.RED_SANDSTONE, Blocks.DARK_OAK_LOG),
            new DType("LE RÉCIF DES OSSEMENTS", "Pluie de flèches toutes les 15 s — planque-toi.",
                    new EntityType[]{EntityType.SKELETON, EntityType.STRAY, gg.echelon.harbor.Harbor.SEA_ARCHER},
                    0, 1.1f, Blocks.BONE_BLOCK, Blocks.BONE_BLOCK),
            new DType("LE BANQUET MAUDIT", "La faim te ronge — mange ce qu'ils lâchent.",
                    new EntityType[]{EntityType.HUSK, EntityType.ZOMBIE_VILLAGER},
                    0, 1.1f, Blocks.HAY_BLOCK, Blocks.SPRUCE_LOG),
            new DType("LA FOSSE DU KRAKEN", "Un jeune kraken garde la fosse.",
                    new EntityType[]{EntityType.DROWNED, EntityType.GUARDIAN},
                    -1, 1.4f, Blocks.DARK_PRISMARINE, Blocks.PRISMARINE_BRICKS),
            new DType("LE PONT FANTÔME", "L'équipage disparaît et réapparaît…",
                    new EntityType[]{EntityType.ZOMBIE, EntityType.SKELETON, gg.echelon.harbor.Harbor.SEA_ENDERMAN},
                    0, 1.2f, Blocks.SOUL_SOIL, Blocks.STRIPPED_DARK_OAK_LOG),
            new DType("LA CHAMBRE DES MARÉES", "Des ondes déferlent du centre — SAUTE.",
                    new EntityType[]{EntityType.DROWNED, EntityType.SKELETON, gg.echelon.harbor.Harbor.SEA_ARCHER},
                    0, 1.2f, Blocks.PRISMARINE_BRICKS, Blocks.SEA_LANTERN),
            new DType("L'ARSENAL ROUILLÉ", "Ennemis blindés — double ration de barils.",
                    new EntityType[]{EntityType.ZOMBIE, EntityType.SKELETON},
                    0, 1.3f, Blocks.IRON_BLOCK, Blocks.ANVIL),
            new DType("LA VOLIÈRE DES TEMPÊTES", "La foudre frappe où tu te tiens.",
                    new EntityType[]{EntityType.SKELETON, EntityType.WITCH, gg.echelon.harbor.Harbor.SEA_ARCHER},
                    0, 1.3f, Blocks.COPPER_BLOCK, Blocks.LIGHTNING_ROD),
            new DType("LE TRÉSOR DU SANS-TÊTE", "Le Capitaine t'attend depuis toujours. Butin doublé.",
                    new EntityType[]{EntityType.WITHER_SKELETON, EntityType.VINDICATOR, gg.echelon.harbor.Harbor.SEA_ENDERMAN},
                    2, 2.0f, Blocks.GOLD_BLOCK, Blocks.GILDED_BLACKSTONE),
    };

    private DungeonTypes() {}
}
