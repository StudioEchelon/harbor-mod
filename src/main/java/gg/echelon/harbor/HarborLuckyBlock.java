package gg.echelon.harbor;

import gg.echelon.harbor.block.LuckyBlock;
import gg.echelon.harbor.game.LuckyDrift;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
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
 * ENREGISTREMENT DU LUCKY BLOCK — fichier NEUF (les enregistreurs partagés
 * {@code HarborBlocks} / {@code HarborNewItems} sont sous pression).
 *
 * <p>Obtention du bloc :</p>
 * <ol>
 *   <li><b>craft</b> — 8 lingots d'or autour d'un coffre
 *       ({@code data/harbor/recipe/lucky_block.json}), la recette historique
 *       du mod Lucky Block ;</li>
 *   <li><b>loot rare</b> — injecté à 6 % dans les coffres vanilla de trésor
 *       enfoui / épave / ruine océanique (thème marin du mod) ;</li>
 *   <li><b>harpon</b> — le débris flottant doré ({@code DriftEntity}
 *       variante 11) rend maintenant 1 à 2 <b>blocs</b> à poser au lieu de
 *       déclencher l'effet en pleine mer.</li>
 * </ol>
 *
 * <p>Dureté 0.45 sans outil requis : il se casse à la main en ~0.7 s, comme un
 * lucky block classique.</p>
 *
 * <p>Câblage : {@code Harbor.onInitialize → HarborLuckyBlock.init()}.</p>
 */
public final class HarborLuckyBlock {

    public static Block LUCKY_BLOCK;
    public static Item LUCKY_BLOCK_ITEM;

    /** proba d'apparition dans un coffre marin vanilla. */
    private static final float LOOT_CHANCE = 0.06f;

    private HarborLuckyBlock() {}

    public static void init() {
        LUCKY_BLOCK = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "lucky_block"),
                new LuckyBlock(AbstractBlock.Settings.create()
                        .strength(0.45f)                  // main nue, ~0.7 s
                        .sounds(BlockSoundGroup.METAL)
                        .dropsNothing()));                // la récompense EST l'événement

        LUCKY_BLOCK_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "lucky_block"),
                new BlockItem(LUCKY_BLOCK, new Item.Settings().rarity(Rarity.RARE)));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(LUCKY_BLOCK_ITEM));

        // ── loot rare : coffres marins vanilla ──
        net.fabricmc.fabric.api.loot.v3.LootTableEvents.MODIFY.register((key, builder, source, lookup) -> {
            if (!source.isBuiltin()) return;
            String path = key.getValue().getPath();
            if (!(path.equals("chests/buried_treasure")
                    || path.equals("chests/shipwreck_treasure")
                    || path.equals("chests/underwater_ruin_big")
                    || path.equals("chests/underwater_ruin_small"))) return;
            builder.pool(net.minecraft.loot.LootPool.builder()
                    .rolls(net.minecraft.loot.provider.number.ConstantLootNumberProvider.create(1))
                    .with(net.minecraft.loot.entry.ItemEntry.builder(LUCKY_BLOCK_ITEM))
                    .conditionally(net.minecraft.loot.condition.RandomChanceLootCondition
                            .builder(LOOT_CHANCE)));
        });

        // planificateur des blocs TEMPORAIRES des issues (cage / toile / neige)
        LuckyDrift.init();
    }
}
