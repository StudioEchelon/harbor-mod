package gg.echelon.harbor;

import gg.echelon.harbor.block.HatcheryBlock;
import gg.echelon.harbor.block.HatcheryBlockEntity;
import gg.echelon.harbor.block.LighthouseBlock;
import gg.echelon.harbor.block.LighthouseBlockEntity;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.component.DataComponentTypes;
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
 * LA FOURNÉE D'ITEMS — enregistrements séparés de {@link HarborBlocks} (fichier
 * partagé sous pression) : fusil à filet, jeton de laboratoire, écloserie.
 * Les 4 armes en zircon vivent avec leur combat dans
 * {@link gg.echelon.harbor.game.ZirconWeapons}.
 *
 * <p>Appelé APRÈS {@link HarborBlocks#init()} (les munitions CARTRIDGES doivent
 * exister) et AVANT {@link gg.echelon.harbor.game.Crates#init()} (le jeton est
 * dans la table des caisses).</p>
 */
public final class HarborNewItems {

    /** fusil à pompe à filet : pompe au-dessus de l'espingole + filet en sneak. */
    public static Item NET_SHOTGUN;
    /** jeton de laboratoire : épique, brillant, clic droit = crédit gratuit. */
    public static Item LAB_TOKEN;
    /** l'écloserie : machine d'élevage marin du raft. */
    public static Block HATCHERY;
    public static Item HATCHERY_ITEM;
    public static BlockEntityType<HatcheryBlockEntity> HATCHERY_BE;
    /** le phare défensif : tour anti-hostiles au faisceau de lumière. */
    public static Block LIGHTHOUSE;
    public static Item LIGHTHOUSE_ITEM;
    public static BlockEntityType<LighthouseBlockEntity> LIGHTHOUSE_BE;

    private HarborNewItems() {}

    public static void init() {
        // ── FUSIL À POMPE À FILET — un cran au-dessus de l'espingole (9 plombs,
        //    9°, 12 blocs, 1.8/plomb, cd 20, chargeur 4) : 10 plombs un peu plus
        //    serrés, plus loin et plus forts, mais chargeur 3 et reload plus long.
        //    (pellets, spread°, portée, dégâts/plomb, cooldown, recul, boom, chargeur, reload)
        NET_SHOTGUN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "net_shotgun"),
                new gg.echelon.harbor.item.NetShotgunItem(
                        new Item.Settings().maxCount(1).rarity(Rarity.RARE),
                        10, 8f, 13, 2.0f, 22, 0.32f, true, 3, 50)
                        .withAds(0.70f, 0.10f)
                        .withAmmo(() -> HarborBlocks.CARTRIDGES));

        // ── JETON DE LABORATOIRE — épique + glint forcé (« brillant ») ──
        LAB_TOKEN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "lab_token"),
                new gg.echelon.harbor.item.LabTokenItem(new Item.Settings()
                        .rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        // ── ÉCLOSERIE — bloc-machine unique (modèle en textures vanilla,
        //    pattern lab/emerald_anvil) ──
        HATCHERY = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "hatchery"),
                new HatcheryBlock(AbstractBlock.Settings.create()
                        .strength(1.8f).sounds(BlockSoundGroup.COPPER)));
        HATCHERY_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "hatchery"),
                new BlockItem(HATCHERY, new Item.Settings().rarity(Rarity.UNCOMMON)));
        HATCHERY_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "hatchery"),
                FabricBlockEntityTypeBuilder.create(HatcheryBlockEntity::new, HATCHERY).build());

        // ── PHARE DÉFENSIF — tour rendue par BER (base MODEL + reste client),
        //    luminance max : le phare éclaire réellement son coin de raft ──
        LIGHTHOUSE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "lighthouse"),
                new LighthouseBlock(AbstractBlock.Settings.create()
                        .strength(2.5f).sounds(BlockSoundGroup.STONE)
                        .luminance(s -> 15).nonOpaque()));
        LIGHTHOUSE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "lighthouse"),
                new BlockItem(LIGHTHOUSE, new Item.Settings().rarity(Rarity.RARE)));
        LIGHTHOUSE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "lighthouse"),
                FabricBlockEntityTypeBuilder.create(LighthouseBlockEntity::new, LIGHTHOUSE).build());

        // onglet créatif Harbor existant (pattern HarborWeapons : pas de retouche
        // du builder de HarborBlocks, fichier sous pression)
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(NET_SHOTGUN);
            entries.add(LAB_TOKEN);
            entries.add(HATCHERY_ITEM);
            entries.add(LIGHTHOUSE_ITEM);
        });
    }
}
