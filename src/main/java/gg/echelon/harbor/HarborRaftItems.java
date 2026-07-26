package gg.echelon.harbor;

import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.AxeItem;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.SpyglassItem;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterials;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;

/** Les emblématiques de Raft qui manquaient : grill, pluie, hamac, sac… */
public final class HarborRaftItems {

    public static Block GRILL;
    public static Item GRILL_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.GrillBlockEntity> GRILL_BE;
    public static Block RAIN_COLLECTOR;
    public static Item RAIN_COLLECTOR_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.RainCollectorBlockEntity> RAIN_COLLECTOR_BE;
    public static Block HAMMOCK;
    public static Item HAMMOCK_ITEM;
    public static Item WATER_JAR;
    public static Item SCRAP_AXE;
    public static Item SCRAP_SPEAR;
    public static Item PAINT_BRUSH;
    public static Item SPYGLASS;
    public static Item LIFEBUOY;
    public static Item BACKPACK;
    public static Item RECEIVER;
    public static Item DIVING_LAMP;

    private HarborRaftItems() {}

    private static Identifier id(String path) { return Identifier.of(Harbor.MOD_ID, path); }

    public static void init() {
        // ── grill : cuit les recettes de four, une pièce à la fois ────
        GRILL = Registry.register(Registries.BLOCK, id("grill"),
                new gg.echelon.harbor.block.GrillBlock(AbstractBlock.Settings.create()
                        .strength(1.5f).sounds(BlockSoundGroup.METAL).nonOpaque()));
        GRILL_ITEM = Registry.register(Registries.ITEM, id("grill"),
                new BlockItem(GRILL, new Item.Settings()));
        GRILL_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("grill"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.GrillBlockEntity::new, GRILL).build());

        // ── récupérateur d'eau de pluie ───────────────────────────────
        RAIN_COLLECTOR = Registry.register(Registries.BLOCK, id("rain_collector"),
                new gg.echelon.harbor.block.RainCollectorBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        RAIN_COLLECTOR_ITEM = Registry.register(Registries.ITEM, id("rain_collector"),
                new BlockItem(RAIN_COLLECTOR, new Item.Settings()));
        RAIN_COLLECTOR_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("rain_collector"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.RainCollectorBlockEntity::new, RAIN_COLLECTOR).build());

        // ── hamac : spawn + skip de nuit d'équipage ───────────────────
        HAMMOCK = Registry.register(Registries.BLOCK, id("hammock"),
                new gg.echelon.harbor.block.HammockBlock(AbstractBlock.Settings.create()
                        .strength(0.4f).sounds(BlockSoundGroup.WOOL).nonOpaque().noCollision()));
        HAMMOCK_ITEM = Registry.register(Registries.ITEM, id("hammock"),
                new BlockItem(HAMMOCK, new Item.Settings()));

        // ── jarre d'eau : 6 gorgées ───────────────────────────────────
        WATER_JAR = Registry.register(Registries.ITEM, id("water_jar"),
                new gg.echelon.harbor.item.WaterJarItem(new Item.Settings().maxCount(1).maxDamage(7)));

        // ── outils en ferraille ───────────────────────────────────────
        SCRAP_AXE = Registry.register(Registries.ITEM, id("scrap_axe"),
                new AxeItem(ToolMaterials.IRON, new Item.Settings().maxDamage(180)
                        .attributeModifiers(AxeItem.createAttributeModifiers(ToolMaterials.IRON, 5.5f, -3.1f))));
        SCRAP_SPEAR = Registry.register(Registries.ITEM, id("scrap_spear"),
                new SwordItem(ToolMaterials.IRON, new Item.Settings().maxDamage(160)
                        .attributeModifiers(SwordItem.createAttributeModifiers(ToolMaterials.IRON, 3, -2.6f))));

        // ── pinceau : recolore la laine ───────────────────────────────
        PAINT_BRUSH = Registry.register(Registries.ITEM, id("paint_brush"),
                new gg.echelon.harbor.item.PaintBrushItem(new Item.Settings().maxCount(1)));

        // ── longue-vue : zoom au clic droit maintenu (UseAction vanilla) ─
        SPYGLASS = Registry.register(Registries.ITEM, id("longue_vue"),
                new SpyglassItem(new Item.Settings().maxCount(1)));

        // ── bouée de sauvetage ────────────────────────────────────────
        LIFEBUOY = Registry.register(Registries.ITEM, id("lifebuoy"),
                new gg.echelon.harbor.item.LifebuoyItem(new Item.Settings().maxCount(1)));

        // ── sac à dos 9 slots ─────────────────────────────────────────
        BACKPACK = Registry.register(Registries.ITEM, id("backpack"),
                new gg.echelon.harbor.item.BackpackItem(new Item.Settings().maxCount(1)));

        // ── récepteur : placeholder de la progression antenne+signal ──
        RECEIVER = Registry.register(Registries.ITEM, id("receiver"),
                new Item(new Item.Settings().maxCount(1)) {
                    @Override
                    public void appendTooltip(net.minecraft.item.ItemStack stack,
                                              TooltipContext context,
                                              java.util.List<net.minecraft.text.Text> tooltip,
                                              net.minecraft.item.tooltip.TooltipType type) {
                        tooltip.add(net.minecraft.text.Text.translatable("item.harbor.receiver.lore")
                                .formatted(net.minecraft.util.Formatting.GRAY, net.minecraft.util.Formatting.ITALIC));
                    }
                });

        // ── lampe de plongée : éclaire VRAIMENT sous l'eau (effet 100 % client,
        //    aucun coût serveur — cf. client.fx.DivingLampFx). Tenue en main ou en
        //    seconde main sous l'eau : dissipe la pénombre autour du plongeur. ──
        DIVING_LAMP = Registry.register(Registries.ITEM, id("diving_lamp"),
                new Item(new Item.Settings().maxCount(1).rarity(net.minecraft.util.Rarity.UNCOMMON)) {
                    @Override
                    public void appendTooltip(net.minecraft.item.ItemStack stack,
                                              TooltipContext context,
                                              java.util.List<net.minecraft.text.Text> tooltip,
                                              net.minecraft.item.tooltip.TooltipType type) {
                        tooltip.add(net.minecraft.text.Text.translatable("item.harbor.diving_lamp.lore")
                                .formatted(net.minecraft.util.Formatting.AQUA, net.minecraft.util.Formatting.ITALIC));
                    }
                });
    }
}
