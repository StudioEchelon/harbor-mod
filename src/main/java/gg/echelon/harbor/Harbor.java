package gg.echelon.harbor;

import gg.echelon.harbor.game.Portals;
import gg.echelon.harbor.network.PortalSyncPayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Harbor implements ModInitializer {

    public static final String MOD_ID = "harbor";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SharkEntity> SHARK =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "shark"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SharkEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(1.5f, 0.95f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.KrakenEntity> KRAKEN =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "kraken"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.KrakenEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(9f, 13f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.RumBottleEntity> RUM_BOTTLE_ENTITY =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "rum_bottle"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.RumBottleEntity>create(
                            gg.echelon.harbor.entity.RumBottleEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.25f, 0.25f).build());

    /** crochet lancé du hook de raft (tir chargé + corde). */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.HookProjectileEntity> HOOK_PROJECTILE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "hook_projectile"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.HookProjectileEntity>create(
                            gg.echelon.harbor.entity.HookProjectileEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.30f, 0.30f).build());

    /** bouchon de la canne à trois hameçons (3 lignes indépendantes par joueur). */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.TripleBobberEntity> TRIPLE_BOBBER =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "triple_bobber"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.TripleBobberEntity>create(
                            gg.echelon.harbor.entity.TripleBobberEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.25f, 0.25f)
                            .maxTrackingRange(6).build());

    /** tombe-baril flottante (mort en pleine mer) : bobe sur la houle, porte le loot. */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.GraveEntity> GRAVE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "grave"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.GraveEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.9f, 0.9f)
                            .maxTrackingRange(12).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.DriftEntity> DRIFT =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "drift"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.DriftEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.95f, 0.8f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SeaCreeperEntity> SEA_CREEPER =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "sea_creeper"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SeaCreeperEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.6f, 1.7f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SeaArcherEntity> SEA_ARCHER =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "sea_archer"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SeaArcherEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.6f, 1.99f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SeaEndermanEntity> SEA_ENDERMAN =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "sea_enderman"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SeaEndermanEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.6f, 2.9f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.LanternfishEntity> LANTERNFISH =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "lanternfish"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.LanternfishEntity::new,
                            net.minecraft.entity.SpawnGroup.WATER_AMBIENT).dimensions(0.5f, 0.3f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.AbyssAnglerEntity> ABYSS_ANGLER =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "abyss_angler"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.AbyssAnglerEntity::new,
                            net.minecraft.entity.SpawnGroup.WATER_AMBIENT).dimensions(0.9f, 0.6f).build());

    // ── 12 mobs aquatiques (faune Harbor) ──────────────────────────────
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.ChestTurtleEntity> CHEST_TURTLE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "chest_turtle"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.ChestTurtleEntity::new,
                            net.minecraft.entity.SpawnGroup.CREATURE).dimensions(1.1f, 0.7f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.JellyfishEntity> JELLYFISH =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "jellyfish"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.JellyfishEntity::new,
                            net.minecraft.entity.SpawnGroup.WATER_AMBIENT).dimensions(0.6f, 0.9f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SardineSchoolEntity> SARDINE_SCHOOL =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "sardine_school"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SardineSchoolEntity::new,
                            net.minecraft.entity.SpawnGroup.WATER_AMBIENT).dimensions(0.9f, 0.5f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.MantaRayEntity> MANTA_RAY =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "manta_ray"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.MantaRayEntity::new,
                            net.minecraft.entity.SpawnGroup.CREATURE).dimensions(1.8f, 0.4f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.HullCrabEntity> HULL_CRAB =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "hull_crab"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.HullCrabEntity::new,
                            net.minecraft.entity.SpawnGroup.CREATURE).dimensions(0.8f, 0.5f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.PufferGlobeEntity> PUFFER_GLOBE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "puffer_globe"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.PufferGlobeEntity::new,
                            net.minecraft.entity.SpawnGroup.WATER_AMBIENT).dimensions(0.5f, 0.5f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SwordfishEntity> SWORDFISH =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "swordfish"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SwordfishEntity::new,
                            net.minecraft.entity.SpawnGroup.CREATURE).dimensions(1.0f, 0.5f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.MorayEntity> MORAY =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "moray"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.MorayEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.6f, 0.5f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.SirenidEntity> SIRENID =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "sirenid"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.SirenidEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.8f, 1.6f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.KrakenJuvenileEntity> KRAKEN_JUVENILE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "kraken_juvenile"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.KrakenJuvenileEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(1.4f, 1.2f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.HerbivoreSharkEntity> HERBIVORE_SHARK =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "herbivore_shark"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.HerbivoreSharkEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(1.4f, 0.9f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.BullSharkEntity> BULL_SHARK =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "bull_shark"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.BullSharkEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(1.7f, 1.1f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.CannonballEntity> CANNONBALL =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "cannonball"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.CannonballEntity>create(
                            gg.echelon.harbor.entity.CannonballEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.3f, 0.3f).build());

    /** noix de coco lancée : petit projectile lourd qui éclate. */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.CoconutEntity> COCONUT_PROJECTILE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "coconut"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.CoconutEntity>create(
                            gg.echelon.harbor.entity.CoconutEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.25f, 0.25f)
                            .maxTrackingRange(4).trackingTickInterval(10).build());

    /** trait élémentaire zircon (arc + bâton) : feu/glace/magie, thème lu par NBT à l'impact. */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.ZirconBoltEntity> ZIRCON_BOLT =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "zircon_bolt"),
                    net.minecraft.entity.EntityType.Builder.<gg.echelon.harbor.entity.ZirconBoltEntity>create(
                            gg.echelon.harbor.entity.ZirconBoltEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.25f, 0.25f)
                            .maxTrackingRange(8).trackingTickInterval(5).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.MineEntity> MINE =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "mine"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.MineEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(1.0f, 1.0f).build());

    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.CaptainEntity> CAPTAIN =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "captain"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.CaptainEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.9f, 2.7f).build());

    /** FAUX JOUEUR (bot) : mêmes dimensions qu'un joueur, rendu comme un joueur. */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.BotEntity> BOT =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "bot"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.BotEntity::new,
                            net.minecraft.entity.SpawnGroup.MISC).dimensions(0.6f, 1.8f)
                            .maxTrackingRange(48).build());

    /** MIMIC : le baril à dents. Naît d'un DriftEntity de variante 12 qui se révèle. */
    public static final net.minecraft.entity.EntityType<gg.echelon.harbor.entity.MimicEntity> MIMIC =
            net.minecraft.registry.Registry.register(net.minecraft.registry.Registries.ENTITY_TYPE,
                    net.minecraft.util.Identifier.of("harbor", "mimic"),
                    net.minecraft.entity.EntityType.Builder.create(gg.echelon.harbor.entity.MimicEntity::new,
                            net.minecraft.entity.SpawnGroup.MONSTER).dimensions(0.95f, 1.0f)
                            .maxTrackingRange(10).build());

    @Override
    public void onInitialize() {
        gg.echelon.harbor.item.HarborGlint.init();      // composant harbor:glint_tint — AVANT tout enregistrement d'item
        HarborSounds.init();
        gg.echelon.harbor.game.SeaFloorRelief.init();   // relief du fond en tâche de fond (gen flat instantanée)
        gg.echelon.harbor.game.Waila.init();            // réponses au HUD d'identification (bloc visé)
        PayloadTypeRegistry.playS2C().register(PortalSyncPayload.ID, PortalSyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.RaftCrewPayload.ID,
                gg.echelon.harbor.network.RaftCrewPayload.CODEC);
        // aperçu 3D du radeau dans l'écran /raft (S2C : structure, C2S : refresh)
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.RaftPreviewPayload.ID,
                gg.echelon.harbor.network.RaftPreviewPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(gg.echelon.harbor.network.RaftPreviewRequestPayload.ID,
                gg.echelon.harbor.network.RaftPreviewRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.OceanEventPayload.ID,
                gg.echelon.harbor.network.OceanEventPayload.CODEC);
        gg.echelon.harbor.game.OceanEvents.init();
        // gg.echelon.harbor.game.RaftSiege.init();         // DÉSACTIVÉ ouverture 02/08 — hors focus skyblock raft du jour 1
        // gg.echelon.harbor.game.PirateRaid.init();        // DÉSACTIVÉ ouverture 02/08 — hors focus skyblock raft du jour 1
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.LightningPayload.ID,
                gg.echelon.harbor.network.LightningPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.WeatherPayload.ID,
                gg.echelon.harbor.network.WeatherPayload.CODEC);
        gg.echelon.harbor.game.Weather.init();
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.NightPayload.ID,
                gg.echelon.harbor.network.NightPayload.CODEC);
        gg.echelon.harbor.game.Nights.init();   // 4 états de nuit tirés au crépuscule
        gg.echelon.harbor.HarborSubmarine.init();
        HarborRaiders.init();   // mouettes + poissons gloutons (pilleurs de cultures)
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.BossWavePayload.ID,
                gg.echelon.harbor.network.BossWavePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.SeaEventPayload.ID,
                gg.echelon.harbor.network.SeaEventPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.FireZonePayload.ID,
                gg.echelon.harbor.network.FireZonePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(gg.echelon.harbor.network.FirePayload.ID,
                gg.echelon.harbor.network.FirePayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.FirePayload.ID, (payload, context) ->
                        context.server().execute(() -> {
                            var pl = context.player();
                            if (pl.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem gun) {
                                gun.fire(pl.getServerWorld(), pl, payload.ads());
                            }
                        }));
        PayloadTypeRegistry.playC2S().register(gg.echelon.harbor.network.ReloadPayload.ID,
                gg.echelon.harbor.network.ReloadPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.ReloadPayload.ID, (payload, context) ->
                        context.server().execute(() -> {
                            var pl = context.player();
                            if (pl.getMainHandStack().getItem() instanceof gg.echelon.harbor.item.PirateGunItem gun) {
                                gun.reload(pl.getServerWorld(), pl);
                            }
                        }));
        gg.echelon.harbor.game.SeaEvents.init();
        gg.echelon.harbor.game.Rafts.init();
        gg.echelon.harbor.game.RaftPreview.init();   // aperçu 3D vivant de /raft
        gg.echelon.harbor.game.FireZones.init();
        gg.echelon.harbor.game.Coconuts.init();     // noix de coco dans les palmes
        gg.echelon.harbor.game.Islands.init();
        gg.echelon.harbor.game.RaftIslands.init();   // îles + villages flottants des mondes-radeau
        gg.echelon.harbor.game.SeaCaves.init();      // grottes aquatiques creusées dans le plancher océanique
        gg.echelon.harbor.game.OrePebbles.init();    // cailloux à minerais semés sur l'eau (pierre du early-game)
        gg.echelon.harbor.game.OceanStructures.init();
        gg.echelon.harbor.game.Perf.init();
        // gg.echelon.harbor.game.Clans.init();      // DÉSACTIVÉ ouverture 02/08 — sortie de clan gratuite, pas prêt
        gg.echelon.harbor.game.Chat.init();
        // gg.echelon.harbor.game.ClanEvents.init(); // DÉSACTIVÉ ouverture 02/08 — dépend de Clans
        gg.echelon.harbor.game.Wrecks.init();
        gg.echelon.harbor.game.Ranks.init();
        gg.echelon.harbor.game.perms.Perms.init();   // système de permissions (grades, nœuds, temporaires)
        gg.echelon.harbor.game.TabList.init();   // sync rang/clan/TPS pour la tablist Harbor
        gg.echelon.harbor.game.Bots.init();      // faux joueurs (animation d'ambiance) — après TabList
        gg.echelon.harbor.game.BottleXp.init();
        gg.echelon.harbor.game.Echelonium.init();
        gg.echelon.harbor.game.DungeonStats.init();
        gg.echelon.harbor.game.WaterPlacing.init();
        gg.echelon.harbor.game.FloorOres.init();
        gg.echelon.harbor.game.SeaFloorDecor.init();   // décor de fond (kelp/coraux/canyons/balises) budgété — après FloorOres
        gg.echelon.harbor.game.VoiceRelay.init();
        gg.echelon.harbor.game.Emotes.init();
        gg.echelon.harbor.game.Cosmetics.init();   // cosmétiques (chapeaux/capes/effets radeau)
        gg.echelon.harbor.game.Zircon.init();
        gg.echelon.harbor.game.Offshore.init();
        gg.echelon.harbor.game.Thirst.init();
        gg.echelon.harbor.game.SeaWater.init();   // bouteille en verre + mer = eau salée
        gg.echelon.harbor.game.VoiceRooms.init();
        gg.echelon.harbor.game.EmeraldEnchants.init();   // enchantements Émeraude (effets serveur)
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.EcheloniumDataPayload.ID,
                gg.echelon.harbor.network.EcheloniumDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.DungeonDataPayload.ID,
                gg.echelon.harbor.network.DungeonDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.MarketDataPayload.ID,
                gg.echelon.harbor.network.MarketDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(gg.echelon.harbor.network.MarketActionPayload.ID,
                gg.echelon.harbor.network.MarketActionPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.MarketActionPayload.ID, (payload, context) ->
                        context.server().execute(() ->
                                gg.echelon.harbor.game.Market.action(context.player(), payload.op(),
                                        payload.a(), payload.b())));
        PayloadTypeRegistry.playC2S().register(gg.echelon.harbor.network.SortPayload.ID,
                gg.echelon.harbor.network.SortPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.SortPayload.ID, (payload, context) ->
                        context.server().execute(() ->
                                gg.echelon.harbor.game.InventorySorter.handle(context.player(), payload.target())));
        gg.echelon.harbor.game.StackMobs.init();   // empilement de mobs de spawner custom (perf)
        HarborBlocks.init();
        HarborExNihilo.init();      // tamis/marteaux/creusets/compost (Ex Nihilo marin)
        HarborRaftItems.init();     // les emblématiques de Raft (grill, hamac, sac…)
        gg.echelon.harbor.game.BuildTool.init();   // outil de build staff (WorldEdit natif async)
        gg.echelon.harbor.game.MasonWand.init();   // baguette du charpentier (pose en masse + aperçu)
        gg.echelon.harbor.game.Cannons.init();     // artillerie : visée libre, 5 munitions, soute
        HarborFoods.init();         // la table du marin (poissons, soupes, festins)
        HarborRanch.init();         // PHASE 1 « ranch qui paie » : plorts/bocal/aquarium/vivier — APRÈS les foods, AVANT le marché
        gg.echelon.harbor.game.Diet.init();   // régime du marin (vitamines/scorbut + variété) — après les foods

        // ── COMBAT DE MÊLÉE : 5 armes à moveset + feel d'impact (PvP 1.7) ──
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.MeleeHitPayload.ID,
                gg.echelon.harbor.network.MeleeHitPayload.CODEC);
        gg.echelon.harbor.game.HarborWeapons.init();   // longsword / rapier / dague / battleaxe / lance
        gg.echelon.harbor.game.MeleeCombat.init();      // interception des coups + feedback

        // ── LA FOURNÉE : armes en zircon (combat vanilla 1.9), fusil à filet,
        //    jeton de laboratoire, écloserie — AVANT Crates (jeton dans la table)
        gg.echelon.harbor.game.ZirconWeapons.init();   // épée / longue / dague / katana zircon
        gg.echelon.harbor.game.ZirconElement.init();    // bascule de thème feu/glace/magie (sneak+clic)
        gg.echelon.harbor.game.ZirconGear.init();       // outils/hache/arc/bâton zircon thémés
        gg.echelon.harbor.game.ZirconAura.init();       // aura d'armure zircon selon le thème porté
        gg.echelon.harbor.game.NetTrap.init();          // immobilisation filet (fusil à filet)
        HarborNewItems.init();                          // net_shotgun + lab_token + écloserie
        HarborLuckyBlock.init();                        // lucky block cassable + machine à sous (40 issues) — seul lucky gardé le 02/08
        // HarborNitro.init();                             // DÉSACTIVÉ ouverture 02/08 — un seul lucky visible au lancement
        // HarborJobLucky.init();                          // DÉSACTIVÉ ouverture 02/08 — jamais testé à l'écran
        gg.echelon.harbor.item.HarborKeys.init();       // clé rouillée (ouvre les barils verrouillés) — AVANT Crates
        gg.echelon.harbor.game.DriftStats.init();       // compteur de débris ramassés (scoreboard)
        gg.echelon.harbor.game.HarborMelee.init();      // marteaux 2 mains / lances / fouets
        gg.echelon.harbor.game.HarborBows.init();       // arc en ossements / de marée / du guetteur
        gg.echelon.harbor.game.HarborPistols.init();    // 4 pistolets à munition spéciale + bombe de calamar
        gg.echelon.harbor.game.HarborArrows.init();     // 15 munitions custom (arc vanilla + arcs Harbor)
        gg.echelon.harbor.game.JobRelics.init();        // 5 reliques de métier évolutives (5 paliers)
        gg.echelon.harbor.game.RelicForge.init();       // station où l'on ACHÈTE le palier suivant
        HarborAlembic.init();                            // potions Harbor + alambic en sphène
        HarborUndead.init();                             // morts-vivants marins + 3 mini-boss + lanterne
        HarborAquaFarms.init();                         // verger flottant + bac à canne + parc à algues
        HarborAgriculture.init();                       // arrosoir + totem de croissance + corbeaux/épouvantail + tracteur
        HarborCrane.init();                             // grue de récupération (débris passifs)
        HarborAutomation.init();                        // foreuse + concasseur + scie automatique
        gg.echelon.harbor.game.MobBestiary.init();      // bestiaire des créatures (« Pokédex » des mobs)
        // gg.echelon.harbor.game.CombatTower.init();      // DÉSACTIVÉ ouverture 02/08 — hors focus skyblock raft du jour 1
        gg.echelon.harbor.game.AbyssMark.init();        // marque des abysses (+50 % dégâts subis) posée par le phare d'ombre

        HarborOres.init();          // les 5 gemmes du fond marin (sets complets)
        HarborOreEffects.init();    // bonus de set des armures gemmes
        HarborArmor.init();         // 10 sets d'armure de mer + combinaison de plongée
        HarborLights.init();   // torches/lampes/lumières colorées (aura côté client)
        HarborChests.init();   // coffres progressifs (soute / cale / armateur) + coffres-minerais
        gg.echelon.harbor.game.HarborLadders.init();   // échelles rapides fer/or/diamant
        HarborSpikes.init();   // spikes minerais (dégâts croissants)
        HarborHub.init();      // boussole hub verrouillée slot 9 → écran de raccourcis
        HarborMachines.init();  // écran générique des machines à clic droit (grill, tamis, creuset…)
        gg.echelon.harbor.HarborRunes.init();   // table de runes + 20 runes (après HarborMachines : réutilise le screen handler générique)
        HarborAccessories.init();   // ACCESSOIRES (Baubles/Curios) : 5 emplacements + 17 items (/accessoires)
        gg.echelon.harbor.game.Market.init();   // après les items (catalogue)
        gg.echelon.harbor.game.Crates.init();   // crates à clé (roulette)
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                MIMIC, gg.echelon.harbor.entity.MimicEntity.createMimicAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                CAPTAIN, gg.echelon.harbor.entity.CaptainEntity.createCaptainAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                BOT, gg.echelon.harbor.entity.BotEntity.createBotAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SHARK, gg.echelon.harbor.entity.SharkEntity.createSharkAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SEA_CREEPER, net.minecraft.entity.mob.CreeperEntity.createCreeperAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SEA_ARCHER, net.minecraft.entity.mob.AbstractSkeletonEntity.createAbstractSkeletonAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SEA_ENDERMAN, net.minecraft.entity.mob.EndermanEntity.createEndermanAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                KRAKEN, gg.echelon.harbor.entity.KrakenEntity.createKrakenAttributes());
        // poissons des profondeurs : attributs + règles de spawn (que en eau profonde)
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                LANTERNFISH, net.minecraft.entity.passive.FishEntity.createFishAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                ABYSS_ANGLER, net.minecraft.entity.passive.FishEntity.createFishAttributes());
        net.minecraft.entity.SpawnRestriction.register(LANTERNFISH,
                net.minecraft.entity.SpawnLocationTypes.IN_WATER,
                net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,
                gg.echelon.harbor.entity.LanternfishEntity::canSpawnDeep);
        net.minecraft.entity.SpawnRestriction.register(ABYSS_ANGLER,
                net.minecraft.entity.SpawnLocationTypes.IN_WATER,
                net.minecraft.world.Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,
                gg.echelon.harbor.entity.AbyssAnglerEntity::canSpawnVeryDeep);

        // ── attributs des 12 mobs aquatiques ────────────────────────────
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                CHEST_TURTLE, gg.echelon.harbor.entity.ChestTurtleEntity.createTurtleAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                JELLYFISH, gg.echelon.harbor.entity.JellyfishEntity.createJellyfishAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SARDINE_SCHOOL, gg.echelon.harbor.entity.SardineSchoolEntity.createSardineAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                MANTA_RAY, gg.echelon.harbor.entity.MantaRayEntity.createMantaAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                HULL_CRAB, gg.echelon.harbor.entity.HullCrabEntity.createCrabAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                PUFFER_GLOBE, gg.echelon.harbor.entity.PufferGlobeEntity.createPufferAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SWORDFISH, gg.echelon.harbor.entity.SwordfishEntity.createSwordfishAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                MORAY, gg.echelon.harbor.entity.MorayEntity.createMorayAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                SIRENID, gg.echelon.harbor.entity.SirenidEntity.createSirenidAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                KRAKEN_JUVENILE, gg.echelon.harbor.entity.KrakenJuvenileEntity.createKrakenJuvenileAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                HERBIVORE_SHARK, gg.echelon.harbor.entity.HerbivoreSharkEntity.createHerbivoreSharkAttributes());
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(
                BULL_SHARK, gg.echelon.harbor.entity.BullSharkEntity.createBullSharkAttributes());
        gg.echelon.harbor.entity.HarborFaunaSpawner.init();   // spawns naturels + caps locaux
        Portals.init();
        // gg.echelon.harbor.game.Dungeons.init(); // DÉSACTIVÉ ouverture 02/08 — hors focus skyblock raft du jour 1
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.VoteDataPayload.ID,
                gg.echelon.harbor.network.VoteDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.FirestreakDataPayload.ID,
                gg.echelon.harbor.network.FirestreakDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.ThanksPayload.ID,
                gg.echelon.harbor.network.ThanksPayload.CODEC);
        gg.echelon.harbor.game.Votes.init();
        gg.echelon.harbor.game.Spawn.init();   // après Portals : la plateforme donjons pose ses portails
        gg.echelon.harbor.game.Logbook.init();     // journal de bord : objectifs, stats, récompense du jour
        gg.echelon.harbor.game.WikiCommands.init(); // wiki/guide in-game (/wiki, /guide, /aide) → WikiScreen
        gg.echelon.harbor.game.Anchorage.init();   // port d'attache (/ancre)
        gg.echelon.harbor.game.Cargo.init();       // PHASE 3 : cargo lourd (AVANT Graves : détache le cargo en épave publique en premier)
        gg.echelon.harbor.game.Graves.init();      // tombe-baril + faisceau waypoint (AVANT Salvage : capte le loot en premier)
        gg.echelon.harbor.game.Salvage.init();     // épave personnelle après un naufrage
        gg.echelon.harbor.game.Moderation.init();  // outils d'équipage (/annonce, /gel, /discret)
        gg.echelon.harbor.game.AutoMod.init();     // auto-modération du chat (branchée sur Moderation)
        gg.echelon.harbor.game.Notices.init();     // relais des toasts SDF « moddés »
        gg.echelon.harbor.game.Notify.init();      // FIL D'INFOS : point de passage unique des messages
        gg.echelon.harbor.game.FirstCatch.init();  // onboarding : caisse « premier butin » à ~18 s du join
        gg.echelon.harbor.game.AquaFarmGuide.init();   // onboarding fermes aquatiques (nudges one-shot)
        gg.echelon.harbor.game.BlockGuide.init();      // tooltip one-shot à la 1re pose (labo, runes, machines…)
        gg.echelon.harbor.game.PastureFlock.init();    // laine lente + anti-noyade des bêtes de pâturage
        gg.echelon.harbor.game.Achievements.init(); // arbre de 100 succès (8 branches)
        gg.echelon.harbor.game.Homes.init();       // domiciles multi-points (/sethome, /home…)
        gg.echelon.harbor.game.Teleports.init();   // /tpa cross-dimension + /back, /rtp, /tp op
        gg.echelon.harbor.game.Essentials.init();  // /afk, /near, /playtime, /seen + utilitaires op
        // ── parité EssentialsX : le reste des commandes serveur ──
        gg.echelon.harbor.game.Social.init();       // /list, /whois, /msgtoggle, /ignore, /unignore
        gg.echelon.harbor.game.Nicks.init();         // /nick, /realname (cosmétique, rang élevé)
        gg.echelon.harbor.game.Profiles.init();      // /profil : teinte d'accent + skin Harbor
        gg.echelon.harbor.game.OceanRings.init();    // anneaux de danger autour du radeau
        gg.echelon.harbor.game.Warps.init();         // /setwarp, /delwarp, /warps, /warp <nom>
        gg.echelon.harbor.game.Kits.init();          // /kit, /kits (cooldown persisté)
        gg.echelon.harbor.game.ItemCommands.init();  // /give, /i, /more, /repair, /enchant, /hat, /ci
        gg.echelon.harbor.game.WorldCommands.init(); // /time, /day, /night, /weather, /sun, /ptime, /pweather
        gg.echelon.harbor.game.MoveCommands.init();  // /speed
        gg.echelon.harbor.game.CoinZ.init();          // CoinZ PREMIUM (boutique web/votes, solde persistant par UUID) + /coinz
        gg.echelon.harbor.game.Gold.init();           // OR, monnaie de progression en jeu (shop/HDV/loto/pay) — migre les CoinZ au 1er run
        gg.echelon.harbor.game.GoldCommands.init();   // /or (solde) + /or give|take|set (admin)
        gg.echelon.harbor.game.Jobs.init();           // MÉTIERS : 5 métiers, 50 niveaux, paliers d'Or/clés (/metiers) — après Gold
        gg.echelon.harbor.game.JobTools.init();       // OUTILS DE MÉTIER : 1 item signature par profession (niv. 15) — après Jobs
        gg.echelon.harbor.game.LumberTools.init();    // OUTILS DE BÛCHERON : 5 outils de coupe à mécanique propre — après JobTools
        HarborFisher.init();                          // PÊCHE AVANCÉE : appâts, foëne, nasse, canne des abysses, trophées — après JobTools
        // RÉPUTATION RETIRÉE (décision patron, 02/08) : plus de commande ni de
        // suivi. La classe reste chargée — Cargo et Achievements lisent encore
        // ses barèmes — mais rien ne s'enregistre et /reputation n'existe plus.
        // gg.echelon.harbor.game.Reputation.init();
        gg.echelon.harbor.game.HullTiers.init();      // PHASE 3 : paliers de coque (stats, /coque) — après CoinZ/Reputation
        gg.echelon.harbor.game.ShopApi.init();        // endpoint HTTP boutique/vote (127.0.0.1:8787) + HUD merci
        // gg.echelon.harbor.game.VotifierServer.init(); // DÉSACTIVÉ ouverture 02/08 — port TCP 8192 exposé Internet, jamais testé
        // gg.echelon.harbor.game.PremiumShop.init();    // DÉSACTIVÉ ouverture 02/08 — argent réel, jamais testé
        gg.echelon.harbor.game.BattlePass.init();     // /battlepass (3 rangées, paliers, achats CoinZ)
        // gg.echelon.harbor.game.Voyages.init();        // DÉSACTIVÉ ouverture 02/08 — jamais testé à l'écran
        gg.echelon.harbor.game.Quests.init();         // QUÊTES DU JOUR (/daily) — après Gold/Jobs/BattlePass/Crates/DungeonStats
        gg.echelon.harbor.game.QuestLine.init();      // LIGNE DE QUÊTES (/quetes, arbre) — pilier 2 V1, mêmes dépendances
        // gg.echelon.harbor.game.Firestreak.init();     // DÉSACTIVÉ ouverture 02/08 — jamais testé à l'écran
        gg.echelon.harbor.game.Voteparty.init();      // compteur global de votes + voteparty (/voteparty, /vote add) — après Crates
        // ── PHASE 4 : MER PARTAGÉE & WORLD EVENTS (opt-in) ──
        PayloadTypeRegistry.playS2C().register(gg.echelon.harbor.network.WorldEventPayload.ID,
                gg.echelon.harbor.network.WorldEventPayload.CODEC);
        // gg.echelon.harbor.game.Expedition.init();     // DÉSACTIVÉ ouverture 02/08 — hors focus skyblock raft du jour 1
        gg.echelon.harbor.game.WorldEvents.init();     // Fort Hanté / Navire Fantôme / Kraken à l'horizon
        gg.echelon.harbor.game.Economy.init();        // /balance, /pay, /baltop (branchés sur CoinZ)
        // ── PHASE 5 : ENDGAME & PRESTIGE (le haut de la courbe) ──
        gg.echelon.harbor.game.Research.init();       // arbre de recherche data-driven (PR + 5 branches-métier) + /recherche
        gg.echelon.harbor.game.EmeraldAnvil.init();   // enclume en émeraude : station des Enchantements Émeraude — après HarborBlocks/EmeraldEnchants
        gg.echelon.harbor.game.Prestige.init();       // Grand Départ (prestige, bonus permanents, anti-wipe) + /granddepart /prestige
        gg.echelon.harbor.game.Bestiary.init();       // bestiaire des espèces + récompenses de complétion + /bestiaire
        gg.echelon.harbor.game.Progression.init();    // score composite « des plus avancés » (cache 1×/min + persistance) — avant Leaderboards
        gg.echelon.harbor.game.Leaderboards.init();   // classements agrégés + /classements /classement
        gg.echelon.harbor.game.Exchange.init();       // bourse CoinZ↔émeraude↔PR (plafonds/jour) + /bourse
        gg.echelon.harbor.game.ScoreboardHud.init();  // scoreboard vanilla (sidebar, par joueur) — après CoinZ/Research/Voyages/Reputation
        gg.echelon.harbor.game.MiscCommands.init();  // /suicide, /ping, /top, /jump, /ext, /wb, /ec, /anvil…
        gg.echelon.harbor.game.Loto.init();          // /loto : bingo français (tickets CoinZ, tirage ~2 s) — après CoinZ
        gg.echelon.harbor.game.Shop.init();          // /shop : boutique du serveur à prix fixes (CoinZ) — après CoinZ/HarborBlocks
        gg.echelon.harbor.game.Lab.init();           // /labo : laboratoire de recherche (améliorations à niveaux) — après CoinZ
        LOGGER.info("Harbor — cap sur l'horizon. ⚓");
    }
}
