package gg.echelon.harbor;

import gg.echelon.harbor.block.FishTrapBlock;
import gg.echelon.harbor.block.FishTrapBlockEntity;
import gg.echelon.harbor.game.Fishing;
import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.item.AbyssRodItem;
import gg.echelon.harbor.item.BaitItem;
import gg.echelon.harbor.item.FilletKnifeItem;
import gg.echelon.harbor.item.FisherHatItem;
import gg.echelon.harbor.item.FoeneItem;
import gg.echelon.harbor.item.GatedBlockItem;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.item.Item;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

import java.util.List;
import java.util.Map;

/**
 * LA MALLE DU PÊCHEUR — enregistrements de l'extension pêche (fichier NEUF,
 * pattern {@link HarborNewItems} : zéro retouche des registres partagés).
 *
 * <table>
 *   <tr><th>item</th><th>niv. pêcheur</th><th>mécanique</th></tr>
 *   <tr><td>5 appâts</td><td>—</td><td>clic droit sur une canne, cf. {@link Fishing.Bait}</td></tr>
 *   <tr><td>Harpon-foëne</td><td>10</td><td>embroche un poisson à 12 blocs, drops aspirés</td></tr>
 *   <tr><td>Nasse</td><td>20</td><td>piège passif appâtable (cale 8)</td></tr>
 *   <tr><td>Couteau à fileter</td><td>25</td><td>1 poisson cru → 2 filets + 6 % nacre</td></tr>
 *   <tr><td>Canne des abysses</td><td>30</td><td>pêche les profondeurs, la NUIT seulement</td></tr>
 *   <tr><td>Chapeau de pêcheur</td><td>40</td><td>+8 % prise bonus, +2 % trophée, 20 % d'appâts sauvés</td></tr>
 * </table>
 *
 * <p>Appelé APRÈS {@link gg.echelon.harbor.game.JobTools#init()}.</p>
 */
public final class HarborFisher {

    // appâts (l'ordre suit Fishing.Bait)
    public static Item MUDWORM_BAIT, SHRIMP_BAIT, GLOW_BAIT, CHROME_LURE, ROE_BAIT;
    // items uniques
    public static Item FOENE, ABYSS_ROD, FILLET_KNIFE, FISHER_HAT;
    // ressources
    public static Item FISH_FILLET, NACRE;
    // nasse
    public static Block FISH_TRAP;
    public static Item FISH_TRAP_ITEM;
    public static BlockEntityType<FishTrapBlockEntity> FISH_TRAP_BE;

    private HarborFisher() {}

    private static Identifier id(String name) { return Identifier.of(Harbor.MOD_ID, name); }

    private static Item bait(Fishing.Bait b) {
        return Registry.register(Registries.ITEM, id(b.id),
                new BaitItem(b, new Item.Settings().maxCount(64)));
    }

    public static void init() {
        // ── LES 5 APPÂTS ──
        MUDWORM_BAIT = bait(Fishing.Bait.MUDWORM);
        SHRIMP_BAIT = bait(Fishing.Bait.SHRIMP);
        GLOW_BAIT = bait(Fishing.Bait.GLOW);
        CHROME_LURE = bait(Fishing.Bait.CHROME);
        ROE_BAIT = bait(Fishing.Bait.ROE);

        // ── RESSOURCES : filet de poisson (nourriture propre) + nacre ──
        FISH_FILLET = Registry.register(Registries.ITEM, id("fish_fillet"),
                new Item(new Item.Settings().food(new FoodComponent.Builder()
                        .nutrition(3).saturationModifier(0.4f).build())));
        NACRE = Registry.register(Registries.ITEM, id("nacre"),
                new Item(new Item.Settings().rarity(Rarity.UNCOMMON)));

        // ── HARPON-FOËNE (niv. 10) ──
        FOENE = Registry.register(Registries.ITEM, id("foene"),
                new FoeneItem(new Item.Settings().maxCount(1).maxDamage(250).rarity(Rarity.UNCOMMON)));

        // ── COUTEAU À FILETER (niv. 25) ──
        FILLET_KNIFE = Registry.register(Registries.ITEM, id("fillet_knife"),
                new FilletKnifeItem(new Item.Settings().maxCount(1).maxDamage(320).rarity(Rarity.UNCOMMON)));

        // ── CANNE DES ABYSSES (niv. 30) ──
        ABYSS_ROD = Registry.register(Registries.ITEM, id("abyss_rod"),
                new AbyssRodItem(new Item.Settings().maxCount(1).maxDamage(280).rarity(Rarity.RARE)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        // ── CHAPEAU DE PÊCHEUR (niv. 40) — matériau minimal, calque cuir ──
        RegistryEntry<ArmorMaterial> hatMat = Registry.registerReference(Registries.ARMOR_MATERIAL,
                id("fisher_hat"),
                new ArmorMaterial(
                        Map.of(ArmorItem.Type.HELMET, 2),
                        12, SoundEvents.ITEM_ARMOR_EQUIP_LEATHER,
                        () -> Ingredient.ofItems(net.minecraft.item.Items.LEATHER),
                        List.of(new ArmorMaterial.Layer(Identifier.ofVanilla("leather"), "", true)),
                        0f, 0f));
        FISHER_HAT = Registry.register(Registries.ITEM, id("fisher_hat"),
                new FisherHatItem(hatMat, new Item.Settings().maxCount(1)
                        .maxDamage(ArmorItem.Type.HELMET.getMaxDamage(18)).rarity(Rarity.RARE)));

        // ── NASSE (niv. 20 pour poser) ──
        FISH_TRAP = Registry.register(Registries.BLOCK, id("fish_trap"),
                new FishTrapBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.SCAFFOLDING).nonOpaque()));
        FISH_TRAP_ITEM = Registry.register(Registries.ITEM, id("fish_trap"),
                new GatedBlockItem(FISH_TRAP, new Item.Settings().rarity(Rarity.UNCOMMON),
                        Jobs.Job.PECHEUR, 20));
        FISH_TRAP_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("fish_trap"),
                FabricBlockEntityTypeBuilder.create(FishTrapBlockEntity::new, FISH_TRAP).build());

        // onglet créatif Harbor (pattern HarborNewItems)
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                id("harbor"))).register(entries -> {
            entries.add(MUDWORM_BAIT);
            entries.add(SHRIMP_BAIT);
            entries.add(GLOW_BAIT);
            entries.add(CHROME_LURE);
            entries.add(ROE_BAIT);
            entries.add(FOENE);
            entries.add(FISH_TRAP_ITEM);
            entries.add(FILLET_KNIFE);
            entries.add(ABYSS_ROD);
            entries.add(FISHER_HAT);
            entries.add(FISH_FILLET);
            entries.add(NACRE);
        });

        Fishing.init();
    }
}
