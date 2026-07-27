package gg.echelon.harbor;

import gg.echelon.harbor.block.AquaFarmBlock;
import gg.echelon.harbor.block.AquaFarmBlockEntity;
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
 * LES FERMES AQUATIQUES — enregistrements séparés de {@link HarborBlocks}
 * (fichier partagé sous pression, pattern {@link HarborNewItems}) : trois
 * déclinaisons du Potager marin, un seul type de BlockEntity partagé.
 * <ul>
 *   <li>{@code sea_orchard} — verger flottant (pousses → pommes/baies) ;</li>
 *   <li>{@code sea_cane_bed} — bac à canne (canne à sucre, bambou) ;</li>
 *   <li>{@code kelp_pen} — parc à algues (kelp/herbes/cornichons, nourrit
 *       aussi l'écloserie en appâts).</li>
 * </ul>
 */
public final class HarborAquaFarms {

    public static Block SEA_ORCHARD, SEA_CANE_BED, KELP_PEN;
    public static Item SEA_ORCHARD_ITEM, SEA_CANE_BED_ITEM, KELP_PEN_ITEM;
    public static BlockEntityType<AquaFarmBlockEntity> AQUA_FARM_BE;

    private HarborAquaFarms() {}

    public static void init() {
        SEA_ORCHARD = block("sea_orchard", AquaFarmBlock.Kind.ORCHARD, BlockSoundGroup.WOOD);
        SEA_CANE_BED = block("sea_cane_bed", AquaFarmBlock.Kind.CANE, BlockSoundGroup.SAND);
        KELP_PEN = block("kelp_pen", AquaFarmBlock.Kind.KELP, BlockSoundGroup.WET_GRASS);

        SEA_ORCHARD_ITEM = item("sea_orchard", SEA_ORCHARD);
        SEA_CANE_BED_ITEM = item("sea_cane_bed", SEA_CANE_BED);
        KELP_PEN_ITEM = item("kelp_pen", KELP_PEN);

        AQUA_FARM_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "aqua_farm"),
                FabricBlockEntityTypeBuilder.create(AquaFarmBlockEntity::new,
                        SEA_ORCHARD, SEA_CANE_BED, KELP_PEN).build());

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(SEA_ORCHARD_ITEM);
            entries.add(SEA_CANE_BED_ITEM);
            entries.add(KELP_PEN_ITEM);
        });
    }

    private static Block block(String id, AquaFarmBlock.Kind kind, BlockSoundGroup sounds) {
        return Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                new AquaFarmBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(sounds).nonOpaque(), kind));
    }

    private static Item item(String id, Block block) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                new BlockItem(block, new Item.Settings().rarity(Rarity.UNCOMMON)));
    }
}
