package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.LadderBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

/**
 * ÉCHELLES RAPIDES fer / or / diamant.
 *
 * <p>Blocs échelle vanilla (HORIZONTAL_FACING + waterlogged + collision et
 * comportement d'escalade hérités de {@link LadderBlock}) qui font MONTER plus
 * vite. La vitesse est appliquée par {@code LivingEntityClimbMixin} qui appelle
 * {@link #boostClimb} : quand l'entité grimpe UNE de nos échelles, la vélocité
 * verticale montante (≈0.2/tick en vanilla) est multipliée par le facteur du
 * palier — fer ×1.6, or ×2.1, diamant ×2.7.</p>
 *
 * <p>Gating grade : laissé libre (option non retenue) — les trois échelles
 * sont craftables et posables par tous.</p>
 */
public final class HarborLadders {

    public static Block IRON_LADDER;
    public static Block GOLD_LADDER;
    public static Block DIAMOND_LADDER;
    public static Item IRON_LADDER_ITEM;
    public static Item GOLD_LADDER_ITEM;
    public static Item DIAMOND_LADDER_ITEM;

    private static final float IRON_FACTOR = 1.4f;
    private static final float GOLD_FACTOR = 1.8f;
    private static final float DIAMOND_FACTOR = 2.2f;

    private HarborLadders() {}

    public static void init() {
        IRON_LADDER = registerBlock("iron_ladder", 3.0f);
        GOLD_LADDER = registerBlock("gold_ladder", 2.0f);
        DIAMOND_LADDER = registerBlock("diamond_ladder", 4.0f);
        IRON_LADDER_ITEM = registerItem("iron_ladder", IRON_LADDER);
        GOLD_LADDER_ITEM = registerItem("gold_ladder", GOLD_LADDER);
        DIAMOND_LADDER_ITEM = registerItem("diamond_ladder", DIAMOND_LADDER);

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                        Identifier.of(Harbor.MOD_ID, "harbor")))
                .register(entries -> {
                    entries.add(IRON_LADDER_ITEM);
                    entries.add(GOLD_LADDER_ITEM);
                    entries.add(DIAMOND_LADDER_ITEM);
                });
    }

    private static Block registerBlock(String id, float strength) {
        return Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                new LadderBlock(AbstractBlock.Settings.create()
                        .strength(strength).sounds(BlockSoundGroup.LADDER)
                        .nonOpaque().requiresTool()));
    }

    private static Item registerItem(String id, Block block) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                new BlockItem(block, new Item.Settings()));
    }

    /** Facteur d'escalade selon le bloc grimpé (1.0 = vanilla, pas une de nos échelles). */
    private static float factor(Block block) {
        if (block == IRON_LADDER) return IRON_FACTOR;
        if (block == GOLD_LADDER) return GOLD_FACTOR;
        if (block == DIAMOND_LADDER) return DIAMOND_FACTOR;
        return 1.0f;
    }

    /**
     * Appelé par le mixin en fin de {@code applyClimbingSpeed} : si la montée est
     * en cours sur une échelle rapide, on multiplie la vélocité verticale montante.
     */
    public static Vec3d boostClimb(net.minecraft.entity.LivingEntity entity, Vec3d motion) {
        if (motion.y <= 0.0) return motion;   // seulement à la montée
        Block block = entity.getWorld().getBlockState(entity.getBlockPos()).getBlock();
        float f = factor(block);
        if (f <= 1.0f) return motion;
        return new Vec3d(motion.x, motion.y * f, motion.z);
    }
}
