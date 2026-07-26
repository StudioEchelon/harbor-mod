package gg.echelon.harbor;

import gg.echelon.harbor.block.HarborChestBlock;
import gg.echelon.harbor.block.HarborChestBlockEntity;
import gg.echelon.harbor.screen.HarborChestOpenData;
import gg.echelon.harbor.screen.HarborChestScreenHandler;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;

/**
 * COFFRES PROGRESSIFS — registre autonome (câblage : Harbor.onInitialize →
 * HarborChests.init(), HarborClient.onInitializeClient → HarborChestsClient.init()).
 *  · Coffre de soute      9×6  = 54 slots
 *  · Coffre de cale      12×9  = 108 slots
 *  · Coffre d'armateur  16×13  = 208 slots
 */
public final class HarborChests {

    public static Block CARGO_CHEST;        // coffre de soute
    public static Block HOLD_CHEST;         // coffre de cale
    public static Block SHIPOWNER_CHEST;    // coffre d'armateur
    public static Item CARGO_CHEST_ITEM;
    public static Item HOLD_CHEST_ITEM;
    public static Item SHIPOWNER_CHEST_ITEM;

    // ── COFFRES-MINERAIS : un palier par gemme + echelonium ───────────
    // Grille généreuse (> armateur 208). Modèle = cube texturé du bloc de
    // stockage du minerai. Echelonium = le plus gros (256) + gating grade.
    public static final String[] ORE_CHEST_IDS =
            {"larimar", "rhodonite", "malachite", "amber", "sphene", "echelonium"};
    // gems 16×14 = 224 ; echelonium 16×16 = 256
    public static final Block[] ORE_CHESTS = new Block[ORE_CHEST_IDS.length];
    public static final Item[] ORE_CHEST_ITEMS = new Item[ORE_CHEST_IDS.length];

    public static BlockEntityType<HarborChestBlockEntity> CHEST_BE;
    public static ExtendedScreenHandlerType<HarborChestScreenHandler, HarborChestOpenData> CHEST_SCREEN_HANDLER;

    private HarborChests() {}

    public static void init() {
        CARGO_CHEST = registerBlock("cargo_chest", 9, 6);
        HOLD_CHEST = registerBlock("hold_chest", 12, 9);
        SHIPOWNER_CHEST = registerBlock("shipowner_chest", 16, 13);
        CARGO_CHEST_ITEM = registerItem("cargo_chest", CARGO_CHEST);
        HOLD_CHEST_ITEM = registerItem("hold_chest", HOLD_CHEST);
        SHIPOWNER_CHEST_ITEM = registerItem("shipowner_chest", SHIPOWNER_CHEST);

        // coffres-minerais : réutilisent HarborChestBlock/BE/Handler existants,
        // juste un registerBlock + item de plus par minerai.
        for (int i = 0; i < ORE_CHEST_IDS.length; i++) {
            String gem = ORE_CHEST_IDS[i];
            String id = gem + "_chest";
            boolean echelonium = gem.equals("echelonium");
            ORE_CHESTS[i] = echelonium
                    ? registerGatedBlock(id, 16, 16, gem)   // le plus gros → grade requis
                    : registerOreBlock(id, 16, 14, gem);
            ORE_CHEST_ITEMS[i] = registerItem(id, ORE_CHESTS[i]);
        }

        // toutes les variantes partagent LE même BlockEntity dynamique.
        java.util.List<Block> chestBlocks = new java.util.ArrayList<>();
        chestBlocks.add(CARGO_CHEST);
        chestBlocks.add(HOLD_CHEST);
        chestBlocks.add(SHIPOWNER_CHEST);
        for (Block b : ORE_CHESTS) chestBlocks.add(b);
        CHEST_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "harbor_chest"),
                FabricBlockEntityTypeBuilder.create(HarborChestBlockEntity::new,
                        chestBlocks.toArray(new Block[0])).build());

        CHEST_SCREEN_HANDLER = Registry.register(Registries.SCREEN_HANDLER,
                Identifier.of(Harbor.MOD_ID, "harbor_chest"),
                new ExtendedScreenHandlerType<>(HarborChestScreenHandler::new,
                        HarborChestOpenData.PACKET_CODEC));

        // dans l'onglet créatif ⚓ Harbor, sans toucher HarborBlocks
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                        Identifier.of(Harbor.MOD_ID, "harbor")))
                .register(entries -> {
                    entries.add(CARGO_CHEST_ITEM);
                    entries.add(HOLD_CHEST_ITEM);
                    entries.add(SHIPOWNER_CHEST_ITEM);
                    for (Item it : ORE_CHEST_ITEMS) entries.add(it);
                });
    }

    private static Block registerBlock(String id, int cols, int rows) {
        return Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                new HarborChestBlock(AbstractBlock.Settings.create()
                        .strength(2.2f).sounds(BlockSoundGroup.WOOD), cols, rows));
    }

    /** Coffre-minerai standard : modèle coffre 3D texturé minerai (BER). */
    private static Block registerOreBlock(String id, int cols, int rows, String oreId) {
        return Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                new HarborChestBlock(AbstractBlock.Settings.create()
                        .strength(2.2f).sounds(BlockSoundGroup.WOOD), cols, rows, oreId));
    }

    /** Coffre-minerai le plus gros (echelonium) : ouverture réservée à rankIdx ≥ 1. */
    private static Block registerGatedBlock(String id, int cols, int rows, String oreId) {
        return Registry.register(Registries.BLOCK, Identifier.of(Harbor.MOD_ID, id),
                new HarborChestBlock(AbstractBlock.Settings.create()
                        .strength(2.6f).sounds(BlockSoundGroup.METAL), cols, rows, oreId) {
                    @Override
                    protected net.minecraft.util.ActionResult onUse(
                            net.minecraft.block.BlockState state, net.minecraft.world.World world,
                            net.minecraft.util.math.BlockPos pos,
                            net.minecraft.entity.player.PlayerEntity player,
                            net.minecraft.util.hit.BlockHitResult hit) {
                        if (!world.isClient
                                && gg.echelon.harbor.game.Ranks.rankIdx(player.getUuid()) < 1) {
                            player.sendMessage(net.minecraft.text.Text.translatable(
                                    "message.harbor.ore_chest_locked"), true);
                            return net.minecraft.util.ActionResult.SUCCESS;
                        }
                        return super.onUse(state, world, pos, player, hit);
                    }
                });
    }

    private static Item registerItem(String id, Block block) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                new BlockItem(block, new Item.Settings()));
    }
}
