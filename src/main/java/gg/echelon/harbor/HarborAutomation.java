package gg.echelon.harbor;

import gg.echelon.harbor.block.CrusherBlock;
import gg.echelon.harbor.block.CrusherBlockEntity;
import gg.echelon.harbor.block.DrillBlock;
import gg.echelon.harbor.block.DrillBlockEntity;
import gg.echelon.harbor.block.SawmillBlock;
import gg.echelon.harbor.block.SawmillBlockEntity;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * AUTOMATISATION « façon Create » — les trois machines autonomes du mod, plus
 * les poudres métalliques qu'elles produisent. Enregistrements regroupés ici
 * (pattern {@link HarborCrane}) pour ne toucher aucun fichier partagé.
 *
 * <ul>
 *   <li>{@link DrillBlockEntity} FOREUSE : creuse vers le bas, 1 bloc / 8–12 s,
 *       1 charge de carburant par bloc, s'arrête au bedrock ou à plein.</li>
 *   <li>{@link CrusherBlockEntity} CONCASSEUR : minerai brut → 2 poudres
 *       (6 s / broyage, 1 charge), la poudre fond en lingot → rendement ×2.</li>
 *   <li>{@link SawmillBlockEntity} SCIE : abat l'arbre entier devant elle
 *       (128 bûches max), 15 s / arbre, et replante si elle a un plant.</li>
 * </ul>
 *
 * Câblage : Harbor.onInitialize → HarborAutomation.init()
 *           HarborClient.onInitializeClient → les 3 BER.
 */
public final class HarborAutomation {

    public static Block DRILL, CRUSHER, SAWMILL;
    public static Item DRILL_ITEM, CRUSHER_ITEM, SAWMILL_ITEM;
    public static Item IRON_DUST, GOLD_DUST, COPPER_DUST;

    public static BlockEntityType<DrillBlockEntity> DRILL_BE;
    public static BlockEntityType<CrusherBlockEntity> CRUSHER_BE;
    public static BlockEntityType<SawmillBlockEntity> SAWMILL_BE;

    private HarborAutomation() {}

    public static void init() {
        // ── poudres : sorties du concasseur, refondues en lingot au four ──
        IRON_DUST   = reg("iron_dust");
        GOLD_DUST   = reg("gold_dust");
        COPPER_DUST = reg("copper_dust");

        DRILL = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, "drill"),
                new DrillBlock(AbstractBlock.Settings.create()
                        .strength(3.2f).sounds(BlockSoundGroup.METAL).nonOpaque()));
        DRILL_ITEM = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "drill"),
                new BlockItem(DRILL, new Item.Settings().rarity(Rarity.RARE)));
        DRILL_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "drill"),
                FabricBlockEntityTypeBuilder.create(DrillBlockEntity::new, DRILL).build());

        CRUSHER = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, "crusher"),
                new CrusherBlock(AbstractBlock.Settings.create()
                        .strength(3.0f).sounds(BlockSoundGroup.METAL).nonOpaque()));
        CRUSHER_ITEM = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "crusher"),
                new BlockItem(CRUSHER, new Item.Settings().rarity(Rarity.UNCOMMON)));
        CRUSHER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "crusher"),
                FabricBlockEntityTypeBuilder.create(CrusherBlockEntity::new, CRUSHER).build());

        SAWMILL = Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, "sawmill"),
                new SawmillBlock(AbstractBlock.Settings.create()
                        .strength(2.8f).sounds(BlockSoundGroup.METAL).nonOpaque()));
        SAWMILL_ITEM = Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "sawmill"),
                new BlockItem(SAWMILL, new Item.Settings().rarity(Rarity.UNCOMMON)));
        SAWMILL_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "sawmill"),
                FabricBlockEntityTypeBuilder.create(SawmillBlockEntity::new, SAWMILL).build());

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(DRILL_ITEM);
            entries.add(CRUSHER_ITEM);
            entries.add(SAWMILL_ITEM);
            entries.add(IRON_DUST);
            entries.add(GOLD_DUST);
            entries.add(COPPER_DUST);
        });
    }

    private static Item reg(String name) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, name),
                new Item(new Item.Settings()));
    }

    // ── carburant commun aux trois machines ───────────────────────────────
    /** réserve maximale, identique pour les trois machines. */
    public static final int FUEL_CAP = 128;

    /** charges apportées par un item : planches 1, charbon 8, bloc de charbon 80. */
    public static int fuelValue(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        if (stack.isOf(Items.COAL_BLOCK)) return 80;
        if (stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL)) return 8;
        if (stack.isOf(Items.BLAZE_ROD)) return 12;
        if (stack.isIn(ItemTags.PLANKS)) return 1;
        if (stack.isIn(ItemTags.LOGS)) return 4;
        return 0;
    }
}
