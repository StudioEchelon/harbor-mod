package gg.echelon.harbor;

import gg.echelon.harbor.block.RuneTableBlock;
import gg.echelon.harbor.block.RuneTableBlockEntity;
import gg.echelon.harbor.game.Runes;
import gg.echelon.harbor.item.RuneItem;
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

import java.util.EnumMap;
import java.util.Map;

/**
 * LA TABLE DE RUNES — bloc + 20 runes. Système NEUF, complémentaire à
 * l'enclume émeraude ({@link gg.echelon.harbor.game.EmeraldAnvil}, stats
 * brutes) et au labo ({@link gg.echelon.harbor.game.Lab}, arbre de tech) :
 * ici, des modificateurs SITUATIONNELS cumulables (2-3 max) posés sur un
 * item précis, retirables. Voir {@link Runes} pour la logique, {@link
 * RuneTableBlockEntity} pour la fusion auto en table.
 *
 * Câblage : Harbor.onInitialize → HarborRunes.init() (après HarborMachines.init()).
 */
public final class HarborRunes {

    private HarborRunes() {}

    public static Block RUNE_TABLE;
    public static Item RUNE_TABLE_ITEM;
    public static BlockEntityType<RuneTableBlockEntity> RUNE_TABLE_BE;

    public static final Map<Runes.RuneEffect, Item> RUNE_ITEMS = new EnumMap<>(Runes.RuneEffect.class);

    public static void init() {
        RUNE_TABLE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "rune_table"),
                new RuneTableBlock(AbstractBlock.Settings.create()
                        .strength(2.5f).sounds(BlockSoundGroup.AMETHYST_BLOCK).nonOpaque()));
        RUNE_TABLE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "rune_table"),
                new BlockItem(RUNE_TABLE, new Item.Settings()));
        RUNE_TABLE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "rune_table"),
                FabricBlockEntityTypeBuilder.create(RuneTableBlockEntity::new, RUNE_TABLE).build());

        for (Runes.RuneEffect eff : Runes.RuneEffect.values()) {
            Rarity mcRarity = switch (eff.rarity) {
                case COMMUN -> Rarity.COMMON;
                case PEU_COMMUN -> Rarity.UNCOMMON;
                case RARE -> Rarity.RARE;
            };
            Item item = new RuneItem(eff, new Item.Settings().rarity(mcRarity).maxCount(16));
            Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "rune_" + eff.id), item);
            RUNE_ITEMS.put(eff, item);
        }

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(RUNE_TABLE_ITEM);
            for (Item i : RUNE_ITEMS.values()) entries.add(i);
        });

        Runes.init();
    }
}
