package gg.echelon.harbor;

import gg.echelon.harbor.block.CraneBlock;
import gg.echelon.harbor.block.CraneBlockEntity;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * GRUE DE RÉCUPÉRATION — enregistrements séparés (fichiers partagés sous
 * pression, pattern {@link HarborNewItems}). Bloc maître unique, rendu 3D
 * étendu par le BER client (CraneRenderer).
 *
 * Câblage : Harbor.onInitialize → HarborCrane.init()
 *           HarborClient.onInitializeClient → CraneRenderer enregistré.
 */
public final class HarborCrane {

    public static Block CRANE;
    public static Item CRANE_ITEM;
    public static BlockEntityType<CraneBlockEntity> CRANE_BE;

    private HarborCrane() {}

    public static void init() {
        CRANE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "crane"),
                new CraneBlock(AbstractBlock.Settings.create()
                        .strength(2.2f).sounds(BlockSoundGroup.CHAIN).nonOpaque()));
        CRANE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "crane"),
                new BlockItem(CRANE, new Item.Settings().rarity(Rarity.RARE)));
        CRANE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "crane"),
                FabricBlockEntityTypeBuilder.create(CraneBlockEntity::new, CRANE).build());

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries ->
                entries.add(CRANE_ITEM));
    }
}
