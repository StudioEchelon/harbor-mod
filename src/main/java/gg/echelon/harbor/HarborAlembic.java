package gg.echelon.harbor;

import gg.echelon.harbor.block.AlembicBlock;
import gg.echelon.harbor.block.AlembicBlockEntity;
import gg.echelon.harbor.game.HarborPotions;
import gg.echelon.harbor.game.HarborStatusEffects;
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
 * POTIONS AMÉLIORÉES + ALAMBIC EN SPHÈNE — fichier NEUF, isolé de
 * {@link HarborNewItems} (sous pression d'autres chantiers). Ordre : les 4
 * effets d'abord ({@link HarborStatusEffects}), puis les 7 potions
 * ({@link HarborPotions}, qui référencent les effets), puis le bloc.
 */
public final class HarborAlembic {

    public static Block ALEMBIC;
    public static Item ALEMBIC_ITEM;
    public static BlockEntityType<AlembicBlockEntity> ALEMBIC_BE;

    private HarborAlembic() {}

    public static void init() {
        HarborStatusEffects.init();
        HarborPotions.init();

        ALEMBIC = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "alembic"),
                new AlembicBlock(AbstractBlock.Settings.create()
                        .strength(3.0f).sounds(BlockSoundGroup.COPPER).nonOpaque()));
        ALEMBIC_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "alembic"),
                new BlockItem(ALEMBIC, new Item.Settings().rarity(Rarity.RARE)));
        ALEMBIC_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "alembic"),
                FabricBlockEntityTypeBuilder.create(AlembicBlockEntity::new, ALEMBIC).build());

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(ALEMBIC_ITEM);
        });
    }
}
