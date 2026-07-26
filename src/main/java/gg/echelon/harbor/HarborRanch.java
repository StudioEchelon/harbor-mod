package gg.echelon.harbor;

import gg.echelon.harbor.block.VivierBlock;
import gg.echelon.harbor.block.VivierBlockEntity;
import gg.echelon.harbor.item.AquariumPortableItem;
import gg.echelon.harbor.item.BocalCreatureItem;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * PHASE 1 — « LE RANCH QUI PAIE ». Registre dédié de la boucle d'élevage :
 * capturer en mer → mettre en VIVIER → produire des PLORTS hors-ligne →
 * récolter → vendre au HDV en CoinZ → ré-investir (nourriture ×2).
 *
 * Câblage : {@code Harbor.onInitialize → HarborRanch.init()} (APRÈS HarborFoods,
 * car les espèces référencent des nourritures) ;
 * {@code HarborClient → HarborRanchClient.init()} pour le rendu du vivier.
 */
public final class HarborRanch {

    // ── plorts palier 1 (butin passif des viviers) — se vendent en CoinZ ─
    public static Item PLORT_JELLY_PEARL;    // perle de méduse (commune)
    public static Item PLORT_LANTERN_EGG;    // œuf de lanterne
    public static Item PLORT_GLIMMER_SCALE;  // écaille luisante

    // ── plorts palier 2 « abyssaux » (Phase 2) — se vendent en ÉMERAUDES ─
    //    Produits par les espèces RARES zonées (cf. Species). C'est le pont
    //    entre l'économie CoinZ et l'économie émeraude/donjon.
    public static Item PLORT_ABYSS_PEARL;    // perle abyssale (rare)
    public static Item PLORT_VOID_SCALE;     // écaille du vide (très rare)

    // ── outillage d'élevage ─────────────────────────────────────────────
    public static Item CREATURE_JAR;         // bocal-créature (NBT espèce)
    public static Item PORTABLE_AQUARIUM;    // aquarium de poche (stocke des bocaux)

    // ── le vivier ────────────────────────────────────────────────────────
    public static Block VIVIER;
    public static Item VIVIER_ITEM;
    public static BlockEntityType<VivierBlockEntity> VIVIER_BE;

    private HarborRanch() {}

    private static Identifier id(String path) { return Identifier.of(Harbor.MOD_ID, path); }

    public static void init() {
        // ── plorts ──────────────────────────────────────────────────────
        PLORT_JELLY_PEARL = Registry.register(Registries.ITEM, id("plort_jelly_pearl"),
                new Item(new Item.Settings()));
        PLORT_LANTERN_EGG = Registry.register(Registries.ITEM, id("plort_lantern_egg"),
                new Item(new Item.Settings()));
        PLORT_GLIMMER_SCALE = Registry.register(Registries.ITEM, id("plort_glimmer_scale"),
                new Item(new Item.Settings().rarity(Rarity.UNCOMMON)));
        PLORT_ABYSS_PEARL = Registry.register(Registries.ITEM, id("plort_abyss_pearl"),
                new Item(new Item.Settings().rarity(Rarity.RARE)));
        PLORT_VOID_SCALE = Registry.register(Registries.ITEM, id("plort_void_scale"),
                new Item(new Item.Settings().rarity(Rarity.EPIC)));

        // ── bocal + aquarium ─────────────────────────────────────────────
        CREATURE_JAR = Registry.register(Registries.ITEM, id("creature_jar"),
                new BocalCreatureItem(new Item.Settings().maxCount(16)));
        PORTABLE_AQUARIUM = Registry.register(Registries.ITEM, id("portable_aquarium"),
                new AquariumPortableItem(new Item.Settings().maxCount(1).rarity(Rarity.UNCOMMON)));

        // ── vivier (bloc + item + BE) ────────────────────────────────────
        VIVIER = Registry.register(Registries.BLOCK, id("vivier"),
                new VivierBlock(AbstractBlock.Settings.create()
                        .strength(1.0f).sounds(BlockSoundGroup.GLASS).nonOpaque()));
        VIVIER_ITEM = Registry.register(Registries.ITEM, id("vivier"),
                new BlockItem(VIVIER, new Item.Settings()));
        VIVIER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("vivier"),
                FabricBlockEntityTypeBuilder.create(VivierBlockEntity::new, VIVIER).build());
    }

    /**
     * MARCHÉ AUX PLORTS : valeur de vente en CoinZ d'un plort (0 si l'item n'en
     * est pas un). Consommé par {@link gg.echelon.harbor.game.Market} — les
     * plorts communs se vendent, les rares (émeraudes) restent Phase 2.
     */
    public static int plortSellValue(Item item) {
        if (item == PLORT_JELLY_PEARL) return 10;
        if (item == PLORT_LANTERN_EGG) return 16;
        if (item == PLORT_GLIMMER_SCALE) return 22;
        return 0;
    }

    /**
     * PONT PLORTS RARES → ÉMERAUDES (Phase 2) : valeur de vente en ÉMERAUDES
     * d'un plort abyssal (0 si l'item n'en est pas un). Consommé par
     * {@link gg.echelon.harbor.game.Market#sellHand} : les plorts rares
     * financent l'économie émeraude/donjon, elle-même reconvertible en CoinZ
     * (pont émeraude→CoinZ du marché). Les plorts communs restent en CoinZ.
     */
    public static int plortEmeraldValue(Item item) {
        if (item == PLORT_ABYSS_PEARL) return 3;
        if (item == PLORT_VOID_SCALE) return 8;
        return 0;
    }
}
