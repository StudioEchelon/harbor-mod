package gg.echelon.harbor;

import gg.echelon.harbor.block.ExplosiveBarrelBlock;
import gg.echelon.harbor.block.ExplosiveBarrelBlockEntity;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Blocs custom Harbor + onglet créatif ⚓. */
public final class HarborBlocks {

    public static Block EXPLOSIVE_BARREL;
    public static Item EXPLOSIVE_BARREL_ITEM;
    public static Item HARPOON;
    public static Item HARPOON_GUN;
    public static Item RAFT_HOOK;
    public static Item RAFT_HOOK_STONE, RAFT_HOOK_IRON, RAFT_HOOK_GOLD,
            RAFT_HOOK_DIAMOND, RAFT_HOOK_ECHELONIUM;
    /** tiers thematiques 7-20 (cf. RaftHookItem.flags). */
    public static final java.util.Map<String, Item> THEME_HOOKS = new java.util.LinkedHashMap<>();
    public static Item PIRATE_HAT;
    public static Item TROMBLON;
    public static Item PIRATE_PISTOL;
    // arsenal poudre : 5 archétypes (mêmes meshes, gameplay contrasté)
    public static Item LONG_MUSKET;      // sniper
    public static Item CRANK_SMG;        // mitraillette
    public static Item ESPINGOLE;        // pompe multi-plombs
    public static Item REVOLVER;         // 6 coups gros dégâts
    public static Item BURST_CARBINE;    // rafale de 3
    // munitions craftables (fer + poudre) — le reload consomme l'inventaire
    public static Item LIGHT_BULLETS;    // balles légères : pistolet, SMG, carabine
    public static Item HEAVY_BULLETS;    // balles lourdes : revolver, mousquet long
    public static Item CARTRIDGES;       // cartouches : tromblon, espingole
    public static Item RUM_BOTTLE;
    public static Item FLOAT_VEST;
    public static Item DIVING_HELMET;
    public static Block SONAR;
    public static Block ECHELONIUM_ORE;
    public static Item ECHELONIUM_ORE_ITEM;
    public static Item ECHELONIUM;
    public static Item SONAR_ITEM;
    public static Block HELM;
    public static Block COMPUTER;
    public static Item COMPUTER_ITEM;
    public static Block ANTENNA;
    public static Item ANTENNA_ITEM;
    public static Item HELM_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.HelmBlockEntity> HELM_BE;
    public static Block SEA_PLANTER;
    public static Item SEA_PLANTER_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.SeaPlanterBlockEntity> SEA_PLANTER_BE;
    public static Block BANANA_PALM;
    public static Item BANANA_PALM_ITEM;
    public static Item BANANA;
    public static Item ZIRCON_INGOT;
    public static Item ZIRCON_HELMET, ZIRCON_CHESTPLATE, ZIRCON_LEGGINGS, ZIRCON_BOOTS;
    public static Block OFFSHORE_RIG;
    public static Item OFFSHORE_RIG_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.OffshoreRigBlockEntity> OFFSHORE_RIG_BE;
    public static Item CANTEEN;
    public static Block GREEN_REDSTONE;
    public static Item GREEN_REDSTONE_ITEM;
    public static Block PURIFIER;
    public static Item PURIFIER_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.PurifierBlockEntity> PURIFIER_BE;
    public static Block COLLECTOR;
    public static Item COLLECTOR_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.CollectorBlockEntity> COLLECTOR_BE;
    public static Block CANNON;
    public static Item CANNON_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.CannonBlockEntity> CANNON_BE;
    // ── enclume en émeraude : station des Enchantements Émeraude ──
    public static Block EMERALD_ANVIL;
    public static Item EMERALD_ANVIL_ITEM;
    public static Item TREASURE_MAP;
    public static Item DUNGEON_MAP;
    public static Item GOLDEN_TREASURE;
    public static Item EMERALD_BOOK;
    public static Block FISHING_NET;
    public static Item FISHING_NET_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.FishingNetBlockEntity> FISHING_NET_BE;
    public static BlockEntityType<ExplosiveBarrelBlockEntity> EXPLOSIVE_BARREL_BE;
    public static Block CRATE;
    public static Item CRATE_ITEM;
    public static Item CRATE_KEY;
    public static BlockEntityType<gg.echelon.harbor.block.CrateBlockEntity> CRATE_BE;
    public static Block STACK_SPAWNER;
    public static Item STACK_SPAWNER_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.StackSpawnerBlockEntity> STACK_SPAWNER_BE;
    public static Block STACK_BANNER;
    public static Item STACK_BANNER_ITEM;
    public static BlockEntityType<gg.echelon.harbor.block.StackBannerBlockEntity> STACK_BANNER_BE;
    // ── laboratoire de recherche (améliorations à niveaux, façon CoC) ──
    public static Block LAB;
    public static Item LAB_ITEM;
    // ── PHASE 5 « ENDGAME & PRESTIGE » ──
    public static Block RESEARCH_TABLE;
    public static Item RESEARCH_TABLE_ITEM;
    public static Block GRAND_DEPART;
    public static Item GRAND_DEPART_ITEM;
    public static Item PLAN;

    private HarborBlocks() {}

    public static void init() {
        EXPLOSIVE_BARREL = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "explosive_barrel"),
                new ExplosiveBarrelBlock(AbstractBlock.Settings.create()
                        .strength(2.0f).sounds(BlockSoundGroup.WOOD).nonOpaque()));

        EXPLOSIVE_BARREL_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "explosive_barrel"),
                new BlockItem(EXPLOSIVE_BARREL, new Item.Settings()));

        EXPLOSIVE_BARREL_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "explosive_barrel"),
                FabricBlockEntityTypeBuilder.create(ExplosiveBarrelBlockEntity::new, EXPLOSIVE_BARREL).build());

        HARPOON = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "harpoon"),
                new gg.echelon.harbor.item.HarpoonItem(new Item.Settings().maxCount(1)));

        HARPOON_GUN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "harpoon_gun"),
                // grabRange 24 = 4× celle du harpon à main (6) : le fusil va
                // chercher les flottants au large, le harpon ramasse à ses pieds.
                new gg.echelon.harbor.item.HarpoonItem(new Item.Settings().maxCount(1), 26, 30, true, 24.0));

        RAFT_HOOK = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1)));
        // ── TIERS DU CROCHET (pilier économie : bois < pierre < fer < or <
        // diamant < échelonium). Un seul curseur nouveau par palier, recette en
        // chaîne (le crochet précédent + le matériau). Le crochet historique
        // raft_hook EST le tier bois. Échelonium : 25 % de butin bonus.
        RAFT_HOOK_STONE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_stone"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.12f, 1.1f, 1f, 0, 12));
        RAFT_HOOK_IRON = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_iron"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.2f, 1.5f, 1f, 0, 11));
        RAFT_HOOK_GOLD = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_gold"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.2f, 1.6f, 1.35f, 0, 9));
        RAFT_HOOK_DIAMOND = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_diamond"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.35f, 1.7f, 1.35f, 0, 9));
        RAFT_HOOK_ECHELONIUM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_echelonium"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.45f, 1.85f, 1.5f, 25, 8));

        // ── TIERS THEMATIQUES 7-20 : memes curseurs + un effet signature ──
        THEME_HOOKS.put("coral", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_coral"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.0f, 1.1f, 1.6f, 0, 12)));
        THEME_HOOKS.put("blaze", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_blaze"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.1f, 1.2f, 1.0f, 0, 11, "fire")));
        THEME_HOOKS.put("spectral", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_spectral"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.25f, 1.2f, 1.0f, 0, 11, "phase")));
        THEME_HOOKS.put("tide", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_tide"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.15f, 1.3f, 1.0f, 0, 12, "tide")));
        THEME_HOOKS.put("castaway", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_castaway"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        0.75f, 0.9f, 0.8f, 0, 14)));
        THEME_HOOKS.put("anchor", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_anchor"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.1f, 1.9f, 1.3f, 0, 10, "anchor")));
        THEME_HOOKS.put("corsair", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_corsair"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.15f, 1.3f, 1.1f, 15, 11)));
        THEME_HOOKS.put("runic", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_runic"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.2f, 1.5f, 1.0f, 0, 11)));
        THEME_HOOKS.put("captain", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_captain"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.3f, 1.6f, 2.2f, 10, 10)));
        THEME_HOOKS.put("rusty", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_rusty"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        0.8f, 0.9f, 0.9f, 0, 15)));
        THEME_HOOKS.put("siren", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_siren"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.1f, 1.2f, 1.2f, 0, 11, "siren")));
        THEME_HOOKS.put("storm", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_storm"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.15f, 1.3f, 1.0f, 0, 11, "storm")));
        THEME_HOOKS.put("wrecker", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_wrecker"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.1f, 1.2f, 1.0f, 0, 11, "wrecker")));
        THEME_HOOKS.put("kraken", Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raft_hook_kraken"),
                new gg.echelon.harbor.item.RaftHookItem(new Item.Settings().maxCount(1),
                        1.3f, 1.6f, 1.5f, 10, 10, "kraken")));


        PIRATE_HAT = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "pirate_hat"),
                new Item(new Item.Settings().maxCount(1)));

        LIGHT_BULLETS = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "light_bullets"),
                new Item(new Item.Settings()));
        HEAVY_BULLETS = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "heavy_bullets"),
                new Item(new Item.Settings()));
        CARTRIDGES = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "cartridges"),
                new Item(new Item.Settings()));

        // (pellets, spread°, portée, dégâts/plomb, cooldown, recul, boom, chargeur, reload ticks)
        TROMBLON = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "tromblon"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        7, 7.5f, 10, 2.5f, 32, 0.38f, true, 2, 34)
                        .withAmmo(() -> CARTRIDGES));

        PIRATE_PISTOL = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "pirate_pistol"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        1, 1.1f, 24, 6f, 18, 0.12f, false, 6, 26)
                        .withAmmo(() -> LIGHT_BULLETS));

        // SNIPER : dégâts énormes, lent, zoom fort — précis SEULEMENT en visée
        LONG_MUSKET = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "long_musket"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        1, 7f, 80, 22f, 50, 0.45f, false, 2, 55)
                        .withAds(0.03f, 0.55f)
                        .withAmmo(() -> HEAVY_BULLETS));

        // SMG : cadence folle, spread large, faibles dégâts, gros chargeur
        CRANK_SMG = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "crank_smg"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        1, 4.5f, 20, 1.6f, 2, 0.03f, false, 24, 42)
                        .withAds(0.60f, 0.12f)
                        .withAmmo(() -> LIGHT_BULLETS));

        // POMPE : 9 plombs, dévastateur au corps-à-corps, 4 coups
        ESPINGOLE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "espingole"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        9, 9f, 12, 1.8f, 20, 0.30f, true, 4, 46)
                        .withAds(0.70f, 0.10f)
                        .withAmmo(() -> CARTRIDGES));

        // REVOLVER : 6 coups, gros dégâts, précis, reload long
        REVOLVER = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "revolver"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        1, 1.6f, 28, 8f, 13, 0.15f, false, 6, 40)
                        .withAds(0.35f, 0.15f)
                        .withAmmo(() -> HEAVY_BULLETS));

        // CARABINE : rafale de 3, moyenne portée, contrôlable
        BURST_CARBINE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "burst_carbine"),
                new gg.echelon.harbor.item.PirateGunItem(new Item.Settings().maxCount(1),
                        1, 2.2f, 34, 3.5f, 16, 0.10f, false, 18, 34)
                        .withBurst(3, 2)
                        .withAds(0.40f, 0.18f)
                        .withAmmo(() -> LIGHT_BULLETS));

        HELM = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "helm"),
                new gg.echelon.harbor.block.HelmBlock(AbstractBlock.Settings.create()
                        .strength(1.5f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        HELM_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "helm"),
                new BlockItem(HELM, new Item.Settings()));
        HELM_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "helm"),
                FabricBlockEntityTypeBuilder.create(gg.echelon.harbor.block.HelmBlockEntity::new, HELM).build());

        COMPUTER = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "computer"),
                new gg.echelon.harbor.block.ComputerBlock(AbstractBlock.Settings.create()
                        .strength(1.8f).sounds(BlockSoundGroup.METAL)));
        COMPUTER_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "computer"),
                new BlockItem(COMPUTER, new Item.Settings()));
        ANTENNA = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "antenna"),
                new gg.echelon.harbor.block.AntennaBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.METAL).nonOpaque()));
        ANTENNA_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "antenna"),
                new BlockItem(ANTENNA, new Item.Settings()));

        // ── laboratoire de recherche : bloc du raft, clic droit → écran ──
        LAB = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "lab"),
                new gg.echelon.harbor.block.LabBlock(AbstractBlock.Settings.create()
                        .strength(2.0f).sounds(BlockSoundGroup.COPPER)));
        LAB_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "lab"),
                new BlockItem(LAB, new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));

        // ── PHASE 5 : Table de Recherche, Grand Départ, Plan ──
        RESEARCH_TABLE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "research_table"),
                new gg.echelon.harbor.block.ResearchTableBlock(AbstractBlock.Settings.create()
                        .strength(1.8f).sounds(BlockSoundGroup.WOOD)));
        RESEARCH_TABLE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "research_table"),
                new BlockItem(RESEARCH_TABLE, new Item.Settings()));
        GRAND_DEPART = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "grand_depart"),
                new gg.echelon.harbor.block.GrandDepartBlock(AbstractBlock.Settings.create()
                        .strength(3.0f).sounds(BlockSoundGroup.METAL).nonOpaque().luminance(s -> 7)));
        GRAND_DEPART_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "grand_depart"),
                new BlockItem(GRAND_DEPART, new Item.Settings().rarity(net.minecraft.util.Rarity.EPIC)));
        PLAN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "plan"),
                new gg.echelon.harbor.item.PlanItem(new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));

        RUM_BOTTLE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "rum_bottle"),
                new gg.echelon.harbor.item.RumBottleItem(new Item.Settings().maxCount(16)));

        FLOAT_VEST = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "float_vest"),
                new net.minecraft.item.ArmorItem(net.minecraft.item.ArmorMaterials.LEATHER,
                        net.minecraft.item.ArmorItem.Type.CHESTPLATE,
                        new Item.Settings().maxCount(1).component(
                                net.minecraft.component.DataComponentTypes.DYED_COLOR,
                                new net.minecraft.component.type.DyedColorComponent(0xFF8A2B, false))));

        DIVING_HELMET = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "diving_helmet"),
                new net.minecraft.item.ArmorItem(net.minecraft.item.ArmorMaterials.LEATHER,
                        net.minecraft.item.ArmorItem.Type.HELMET,
                        new Item.Settings().maxCount(1).component(
                                net.minecraft.component.DataComponentTypes.DYED_COLOR,
                                new net.minecraft.component.type.DyedColorComponent(0xC77B3F, false))) {
                    @Override
                    public void inventoryTick(net.minecraft.item.ItemStack stack, net.minecraft.world.World world,
                                              net.minecraft.entity.Entity holder, int slot, boolean selected) {
                        if (!world.isClient && world.getTime() % 40 == 0
                                && holder instanceof net.minecraft.entity.player.PlayerEntity pl
                                && pl.getEquippedStack(net.minecraft.entity.EquipmentSlot.HEAD) == stack
                                && pl.isSubmergedInWater()) {
                            pl.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                                    net.minecraft.entity.effect.StatusEffects.WATER_BREATHING, 90, 0, false, false));
                            pl.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                                    net.minecraft.entity.effect.StatusEffects.NIGHT_VISION, 260, 0, false, false));
                        }
                    }
                });

        SONAR = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "sonar"),
                new gg.echelon.harbor.block.SonarBlock(AbstractBlock.Settings.create()
                        .strength(1.5f).sounds(BlockSoundGroup.METAL)));
        SONAR_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "sonar"),
                new BlockItem(SONAR, new Item.Settings()));

        SEA_PLANTER = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "sea_planter"),
                new gg.echelon.harbor.block.SeaPlanterBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        SEA_PLANTER_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "sea_planter"),
                new net.minecraft.item.PlaceableOnWaterItem(SEA_PLANTER, new Item.Settings()));
        SEA_PLANTER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "sea_planter"),
                FabricBlockEntityTypeBuilder.create(gg.echelon.harbor.block.SeaPlanterBlockEntity::new, SEA_PLANTER).build());

        FISHING_NET = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "fishing_net"),
                new gg.echelon.harbor.block.FishingNetBlock(AbstractBlock.Settings.create()
                        .strength(0.5f).sounds(BlockSoundGroup.WOOL).nonOpaque()));
        FISHING_NET_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "fishing_net"),
                new net.minecraft.item.PlaceableOnWaterItem(FISHING_NET, new Item.Settings()));
        FISHING_NET_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "fishing_net"),
                FabricBlockEntityTypeBuilder.create(gg.echelon.harbor.block.FishingNetBlockEntity::new, FISHING_NET).build());

        ECHELONIUM_ORE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "echelonium_ore"),
                new Block(AbstractBlock.Settings.create().strength(4.5f)
                        .sounds(BlockSoundGroup.DEEPSLATE).requiresTool()));
        ECHELONIUM_ORE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "echelonium_ore"),
                new BlockItem(ECHELONIUM_ORE, new Item.Settings()));
        ECHELONIUM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "echelonium"),
                new Item(new Item.Settings()));

        // ── bananier : le farm d'arbres du raft ───────────────────────
        BANANA_PALM = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "banana_palm"),
                new gg.echelon.harbor.block.BananaPalmBlock(AbstractBlock.Settings.create()
                        .strength(0.4f).sounds(BlockSoundGroup.BAMBOO).nonOpaque()
                        .noCollision().ticksRandomly()));
        BANANA_PALM_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "banana_palm"),
                new BlockItem(BANANA_PALM, new Item.Settings()));
        BANANA = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "banana"),
                new Item(new Item.Settings().food(
                        new net.minecraft.component.type.FoodComponent.Builder()
                                .nutrition(4).saturationModifier(0.45f).build())));

        // ── armure en Zircon : 4 modes, teintée par mode (calque cuir) ─
        ZIRCON_INGOT = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zircon_ingot"),
                new Item(new Item.Settings()));
        var zirconMat = Registry.registerReference(Registries.ARMOR_MATERIAL,
                Identifier.of(Harbor.MOD_ID, "zircon"),
                new net.minecraft.item.ArmorMaterial(
                        java.util.Map.of(
                                net.minecraft.item.ArmorItem.Type.BOOTS, 3,
                                net.minecraft.item.ArmorItem.Type.LEGGINGS, 6,
                                net.minecraft.item.ArmorItem.Type.CHESTPLATE, 8,
                                net.minecraft.item.ArmorItem.Type.HELMET, 3),
                        18,
                        net.minecraft.sound.SoundEvents.ITEM_ARMOR_EQUIP_DIAMOND,
                        () -> net.minecraft.recipe.Ingredient.ofItems(ZIRCON_INGOT),
                        java.util.List.of(new net.minecraft.item.ArmorMaterial.Layer(
                                Identifier.ofVanilla("leather"), "", true)),
                        2.0f, 0.05f));
        ZIRCON_HELMET = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zircon_helmet"),
                new net.minecraft.item.ArmorItem(zirconMat, net.minecraft.item.ArmorItem.Type.HELMET,
                        new Item.Settings().maxDamage(net.minecraft.item.ArmorItem.Type.HELMET.getMaxDamage(30))));
        ZIRCON_CHESTPLATE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zircon_chestplate"),
                new net.minecraft.item.ArmorItem(zirconMat, net.minecraft.item.ArmorItem.Type.CHESTPLATE,
                        new Item.Settings().maxDamage(net.minecraft.item.ArmorItem.Type.CHESTPLATE.getMaxDamage(30))));
        ZIRCON_LEGGINGS = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zircon_leggings"),
                new net.minecraft.item.ArmorItem(zirconMat, net.minecraft.item.ArmorItem.Type.LEGGINGS,
                        new Item.Settings().maxDamage(net.minecraft.item.ArmorItem.Type.LEGGINGS.getMaxDamage(30))));
        ZIRCON_BOOTS = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zircon_boots"),
                new net.minecraft.item.ArmorItem(zirconMat, net.minecraft.item.ArmorItem.Type.BOOTS,
                        new Item.Settings().maxDamage(net.minecraft.item.ArmorItem.Type.BOOTS.getMaxDamage(30))));

        // ── plateforme offshore : le tycoon du large ──────────────────
        OFFSHORE_RIG = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "offshore_rig"),
                new gg.echelon.harbor.block.OffshoreRigBlock(AbstractBlock.Settings.create()
                        .strength(2.5f).sounds(BlockSoundGroup.COPPER).nonOpaque()));
        OFFSHORE_RIG_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "offshore_rig"),
                new net.minecraft.item.PlaceableOnWaterItem(OFFSHORE_RIG, new Item.Settings()));
        OFFSHORE_RIG_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "offshore_rig"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.OffshoreRigBlockEntity::new, OFFSHORE_RIG).build());

        // ── soif : gourde + purificateur ──────────────────────────────
        CANTEEN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "canteen"),
                new gg.echelon.harbor.item.CanteenItem(new Item.Settings().maxCount(1).maxDamage(4)));
        PURIFIER = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "purifier"),
                new gg.echelon.harbor.block.PurifierBlock(AbstractBlock.Settings.create()
                        .strength(1.5f).sounds(BlockSoundGroup.COPPER).nonOpaque()));
        PURIFIER_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "purifier"),
                new BlockItem(PURIFIER, new Item.Settings()));
        PURIFIER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "purifier"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.PurifierBlockEntity::new, PURIFIER).build());

        // ── collecteur de débris ──────────────────────────────────────
        COLLECTOR = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "collector"),
                new gg.echelon.harbor.block.CollectorBlock(AbstractBlock.Settings.create()
                        .strength(0.8f).sounds(BlockSoundGroup.WOOL).nonOpaque()));
        COLLECTOR_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "collector"),
                new net.minecraft.item.PlaceableOnWaterItem(COLLECTOR, new Item.Settings()));
        COLLECTOR_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "collector"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.CollectorBlockEntity::new, COLLECTOR).build());

        // ── canon de bord + trésors ───────────────────────────────────
        CANNON = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "cannon"),
                new gg.echelon.harbor.block.CannonBlock(AbstractBlock.Settings.create()
                        .strength(3.0f).sounds(BlockSoundGroup.NETHERITE).nonOpaque()));
        CANNON_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "cannon"),
                new BlockItem(CANNON, new Item.Settings()));
        CANNON_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "cannon"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.CannonBlockEntity::new, CANNON).build());
        TREASURE_MAP = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "treasure_map"),
                new gg.echelon.harbor.item.TreasureMapItem(new Item.Settings().maxCount(1)));
        DUNGEON_MAP = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "dungeon_map"),
                new gg.echelon.harbor.item.DungeonMapItem(
                        new Item.Settings().maxCount(16).rarity(net.minecraft.util.Rarity.UNCOMMON)));
        GOLDEN_TREASURE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "golden_treasure"),
                new Item(new Item.Settings().rarity(net.minecraft.util.Rarity.RARE)));

        // ── enclume en émeraude : clic droit → écran (EmeraldAnvil.open) ──
        EMERALD_ANVIL = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "emerald_anvil"),
                new gg.echelon.harbor.block.EmeraldAnvilBlock(AbstractBlock.Settings.create()
                        .strength(4.0f).sounds(BlockSoundGroup.ANVIL).requiresTool().nonOpaque()));
        EMERALD_ANVIL_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "emerald_anvil"),
                new BlockItem(EMERALD_ANVIL, new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));

        EMERALD_BOOK = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "emerald_book"),
                new gg.echelon.harbor.item.EmeraldBookItem(
                        new Item.Settings().maxCount(1).rarity(net.minecraft.util.Rarity.UNCOMMON)));

        // ── redstone verte : fil posable sur les 6 faces ──────────────
        GREEN_REDSTONE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "green_redstone"),
                new gg.echelon.harbor.block.GreenRedstoneBlock(AbstractBlock.Settings.create()
                        .noCollision().breakInstantly()
                        .pistonBehavior(net.minecraft.block.piston.PistonBehavior.DESTROY)));
        GREEN_REDSTONE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "green_redstone"),
                new BlockItem(GREEN_REDSTONE, new Item.Settings()));

        // ── crate à clé : la roulette du spawn ────────────────────────
        CRATE = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "crate"),
                new gg.echelon.harbor.block.CrateBlock(AbstractBlock.Settings.create()
                        .strength(3.0f).sounds(BlockSoundGroup.WOOD).requiresTool().nonOpaque()));
        CRATE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "crate"),
                new BlockItem(CRATE, new Item.Settings().rarity(net.minecraft.util.Rarity.RARE)));
        CRATE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "crate"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.CrateBlockEntity::new, CRATE).build());
        CRATE_KEY = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "crate_key"),
                new Item(new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));

        // ── spawner custom : alimente le système stackmobs ───────────────
        STACK_SPAWNER = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "stack_spawner"),
                new gg.echelon.harbor.block.StackSpawnerBlock(AbstractBlock.Settings.create()
                        .strength(3.5f).sounds(BlockSoundGroup.METAL).requiresTool().nonOpaque()));
        STACK_SPAWNER_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "stack_spawner"),
                new BlockItem(STACK_SPAWNER, new Item.Settings().rarity(net.minecraft.util.Rarity.RARE)));
        STACK_SPAWNER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "stack_spawner"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.StackSpawnerBlockEntity::new, STACK_SPAWNER).build());

        // ── bannière de stack : rassemble les mobs DÉJÀ là (ne spawne rien) ──
        STACK_BANNER = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, "stack_banner"),
                new gg.echelon.harbor.block.StackBannerBlock(AbstractBlock.Settings.create()
                        .strength(1.5f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        STACK_BANNER_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "stack_banner"),
                new BlockItem(STACK_BANNER, new Item.Settings().rarity(net.minecraft.util.Rarity.UNCOMMON)));
        STACK_BANNER_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "stack_banner"),
                FabricBlockEntityTypeBuilder.create(
                        gg.echelon.harbor.block.StackBannerBlockEntity::new, STACK_BANNER).build());

        RegistryKey<ItemGroup> groupKey = RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"));
        Registry.register(Registries.ITEM_GROUP, groupKey, FabricItemGroup.builder()
                .icon(() -> new ItemStack(EXPLOSIVE_BARREL_ITEM))
                .displayName(Text.literal("⚓ Harbor"))
                .entries((context, entries) -> {
                    entries.add(gg.echelon.harbor.HarborSubmarine.SUBMARINE_ITEM);
                    entries.add(EXPLOSIVE_BARREL_ITEM);
                    entries.add(HARPOON);
                    entries.add(HARPOON_GUN);
                    entries.add(TROMBLON);
                    entries.add(PIRATE_PISTOL);
                    entries.add(LONG_MUSKET);
                    entries.add(CRANK_SMG);
                    entries.add(ESPINGOLE);
                    entries.add(REVOLVER);
                    entries.add(BURST_CARBINE);
                    entries.add(LIGHT_BULLETS);
                    entries.add(HEAVY_BULLETS);
                    entries.add(CARTRIDGES);
                    entries.add(RUM_BOTTLE);
                    entries.add(FLOAT_VEST);
                    entries.add(DIVING_HELMET);
                    entries.add(RAFT_HOOK);
                    entries.add(RAFT_HOOK_STONE);
                    entries.add(RAFT_HOOK_IRON);
                    entries.add(RAFT_HOOK_GOLD);
                    entries.add(RAFT_HOOK_DIAMOND);
                    entries.add(RAFT_HOOK_ECHELONIUM);
                    THEME_HOOKS.values().forEach(entries::add);
                    entries.add(PIRATE_HAT);
                    entries.add(BANANA_PALM_ITEM);
                    entries.add(BANANA);
                    entries.add(ZIRCON_INGOT);
                    entries.add(ZIRCON_HELMET);
                    entries.add(ZIRCON_CHESTPLATE);
                    entries.add(ZIRCON_LEGGINGS);
                    entries.add(ZIRCON_BOOTS);
                    entries.add(OFFSHORE_RIG_ITEM);
                    entries.add(CANTEEN);
                    entries.add(GREEN_REDSTONE_ITEM);
                    entries.add(PURIFIER_ITEM);
                    entries.add(COLLECTOR_ITEM);
                    entries.add(CANNON_ITEM);
                    entries.add(TREASURE_MAP);
                    entries.add(DUNGEON_MAP);
                    entries.add(GOLDEN_TREASURE);
                    entries.add(EMERALD_BOOK);
                    entries.add(EMERALD_ANVIL_ITEM);
                    entries.add(SONAR_ITEM);
                    entries.add(SEA_PLANTER_ITEM);
                    entries.add(FISHING_NET_ITEM);
                    entries.add(ECHELONIUM_ORE_ITEM);
                    entries.add(ECHELONIUM);
                    entries.add(HELM_ITEM);
                    entries.add(COMPUTER_ITEM);
                    entries.add(ANTENNA_ITEM);
                    entries.add(CRATE_ITEM);
                    entries.add(CRATE_KEY);
                    entries.add(STACK_SPAWNER_ITEM);
                    entries.add(STACK_BANNER_ITEM);
                    entries.add(LAB_ITEM);
                    // PHASE 5 « endgame & prestige »
                    entries.add(RESEARCH_TABLE_ITEM);
                    entries.add(GRAND_DEPART_ITEM);
                    entries.add(PLAN);
                    // PHASE 1 « ranch qui paie » (évalués tardivement : déjà enregistrés)
                    entries.add(HarborRanch.VIVIER_ITEM);
                    entries.add(HarborRanch.CREATURE_JAR);
                    entries.add(HarborRanch.PORTABLE_AQUARIUM);
                    entries.add(HarborRanch.PLORT_JELLY_PEARL);
                    entries.add(HarborRanch.PLORT_LANTERN_EGG);
                    entries.add(HarborRanch.PLORT_GLIMMER_SCALE);
                    // emblématiques de Raft (évalués tardivement : déjà enregistrés)
                    entries.add(HarborRaftItems.GRILL_ITEM);
                    entries.add(HarborRaftItems.RAIN_COLLECTOR_ITEM);
                    entries.add(HarborRaftItems.HAMMOCK_ITEM);
                    entries.add(HarborRaftItems.WATER_JAR);
                    entries.add(HarborRaftItems.SCRAP_AXE);
                    entries.add(HarborRaftItems.SCRAP_SPEAR);
                    entries.add(HarborRaftItems.PAINT_BRUSH);
                    entries.add(HarborRaftItems.SPYGLASS);
                    entries.add(HarborRaftItems.LIFEBUOY);
                    entries.add(HarborRaftItems.BACKPACK);
                    entries.add(HarborRaftItems.RECEIVER);
                    entries.add(HarborRaftItems.DIVING_LAMP);
                    // la table du marin
                    entries.add(HarborFoods.RAW_LANTERNFISH);
                    entries.add(HarborFoods.COOKED_LANTERNFISH);
                    entries.add(HarborFoods.RAW_ANGLERFISH);
                    entries.add(HarborFoods.GRILLED_ANGLERFISH);
                    entries.add(HarborFoods.RAW_SHARK_MEAT);
                    entries.add(HarborFoods.COOKED_SHARK_MEAT);
                    entries.add(HarborFoods.SHRIMP_SKEWER);
                    entries.add(HarborFoods.DRIED_SEAWEED);
                    entries.add(HarborFoods.CORAL_SOUP);
                    entries.add(HarborFoods.SUSHI);
                    entries.add(HarborFoods.GULL_EGG);
                    entries.add(HarborFoods.WHOLE_COCONUT);
                    entries.add(HarborFoods.COCONUT);
                    entries.add(HarborFoods.COCONUT_MILK);
                    entries.add(HarborFoods.FRUIT_JUICE);
                    entries.add(HarborFoods.SAILOR_STEW);
                    entries.add(HarborFoods.SEA_BISCUIT);
                })
                .build());
    }
}
