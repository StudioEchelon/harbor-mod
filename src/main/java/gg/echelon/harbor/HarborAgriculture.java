package gg.echelon.harbor;

import gg.echelon.harbor.block.GrowthTotemBlock;
import gg.echelon.harbor.block.GrowthTotemBlockEntity;
import gg.echelon.harbor.block.ScarecrowBlock;
import gg.echelon.harbor.block.ScarecrowBlockEntity;
import gg.echelon.harbor.entity.CrowEntity;
import gg.echelon.harbor.entity.CrowSpawner;
import gg.echelon.harbor.entity.TractorEntity;
import gg.echelon.harbor.item.TractorItem;
import gg.echelon.harbor.item.WateringCanItem;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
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
 * REGISTRE DU CHANTIER AGRICULTURE — tout ce qui touche au potager de raft, en
 * dehors des fichiers partagés sous pression ({@code HarborBlocks},
 * {@code Harbor}) : même pattern que {@link HarborAquaFarms} et
 * {@link HarborRanch}.
 *
 * <ul>
 *   <li><b>Arrosoir</b> ({@link WateringCanItem}) : 8 charges, arrose un 3×3 ;</li>
 *   <li><b>Totem de croissance</b> : pousse passivement les plantes du rayon 6 ;</li>
 *   <li><b>Corbeau</b> + <b>Épouvantail</b> : le nuisible et sa parade usable ;</li>
 *   <li><b>Tracteur</b> : véhicule qui laboure et sème en roulant.</li>
 * </ul>
 *
 * Câblage : une seule ligne {@code HarborAgriculture.init()} dans
 * {@code Harbor.onInitialize()}, et {@code HarborAgricultureClient.init()} côté
 * client pour les deux renderers d'entité.
 */
public final class HarborAgriculture {

    public static Item WATERING_CAN;

    public static Block GROWTH_TOTEM;
    public static Item GROWTH_TOTEM_ITEM;
    public static BlockEntityType<GrowthTotemBlockEntity> GROWTH_TOTEM_BE;

    public static Block SCARECROW;
    public static Item SCARECROW_ITEM;
    public static BlockEntityType<ScarecrowBlockEntity> SCARECROW_BE;

    public static EntityType<CrowEntity> CROW;
    public static EntityType<TractorEntity> TRACTOR;
    public static Item TRACTOR_ITEM;

    private HarborAgriculture() {}

    private static Identifier id(String path) { return Identifier.of(Harbor.MOD_ID, path); }

    public static void init() {
        // ── outil ────────────────────────────────────────────────────
        WATERING_CAN = Registry.register(Registries.ITEM, id("watering_can"),
                new WateringCanItem(new Item.Settings()
                        .maxCount(1)
                        .maxDamage(WateringCanItem.CAPACITY)));

        // ── totem de croissance ──────────────────────────────────────
        GROWTH_TOTEM = Registry.register(Registries.BLOCK, id("growth_totem"),
                new GrowthTotemBlock(AbstractBlock.Settings.create()
                        .strength(2.5f)
                        .sounds(BlockSoundGroup.STONE)
                        .luminance(s -> 7)
                        .nonOpaque()));
        GROWTH_TOTEM_ITEM = Registry.register(Registries.ITEM, id("growth_totem"),
                new BlockItem(GROWTH_TOTEM, new Item.Settings().rarity(Rarity.RARE)));
        GROWTH_TOTEM_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("growth_totem"),
                FabricBlockEntityTypeBuilder.create(GrowthTotemBlockEntity::new, GROWTH_TOTEM).build());

        // ── épouvantail ──────────────────────────────────────────────
        SCARECROW = Registry.register(Registries.BLOCK, id("scarecrow"),
                new ScarecrowBlock(AbstractBlock.Settings.create()
                        .strength(0.8f)
                        .sounds(BlockSoundGroup.WOOD)
                        .nonOpaque()));
        SCARECROW_ITEM = Registry.register(Registries.ITEM, id("scarecrow"),
                new BlockItem(SCARECROW, new Item.Settings().rarity(Rarity.UNCOMMON)));
        SCARECROW_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("scarecrow"),
                FabricBlockEntityTypeBuilder.create(ScarecrowBlockEntity::new, SCARECROW).build());

        // ── corbeau ──────────────────────────────────────────────────
        CROW = Registry.register(Registries.ENTITY_TYPE, id("crow"),
                EntityType.Builder.create(CrowEntity::new, SpawnGroup.CREATURE)
                        .dimensions(0.5f, 0.5f)
                        .maxTrackingRange(48)
                        .build());
        FabricDefaultAttributeRegistry.register(CROW, CrowEntity.createCrowAttributes());
        CrowSpawner.init();

        // ── tracteur ─────────────────────────────────────────────────
        TRACTOR = Registry.register(Registries.ENTITY_TYPE, id("tractor"),
                EntityType.Builder.<TractorEntity>create(TractorEntity::new, SpawnGroup.MISC)
                        .dimensions(1.3f, 1.2f)
                        .maxTrackingRange(80)
                        .trackingTickInterval(2)
                        .build());
        TRACTOR_ITEM = Registry.register(Registries.ITEM, id("tractor"),
                new TractorItem(new Item.Settings().maxCount(1).rarity(Rarity.RARE)));

        // ── onglet créatif Harbor ────────────────────────────────────
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(WATERING_CAN);
            entries.add(GROWTH_TOTEM_ITEM);
            entries.add(SCARECROW_ITEM);
            entries.add(TRACTOR_ITEM);
        });
    }
}
