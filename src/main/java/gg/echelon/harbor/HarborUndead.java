package gg.echelon.harbor;

import gg.echelon.harbor.entity.AlliedSkeletonEntity;
import gg.echelon.harbor.entity.CannoneerSkeletonEntity;
import gg.echelon.harbor.entity.CorsairDrownedEntity;
import gg.echelon.harbor.entity.CrewSkeletonEntity;
import gg.echelon.harbor.entity.DrownedAdmiralEntity;
import gg.echelon.harbor.entity.HarborUndeadSpawner;
import gg.echelon.harbor.entity.IceWalkerEntity;
import gg.echelon.harbor.entity.ReefWitchEntity;
import gg.echelon.harbor.entity.SkeletonKingEntity;
import gg.echelon.harbor.entity.UndeadBossEntity;
import gg.echelon.harbor.entity.UndeadCannonballEntity;
import gg.echelon.harbor.entity.ZombieKingEntity;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.math.BlockPos;

/**
 * REGISTRE du pack « morts-vivants marins » : 6 mobs, 3 mini-boss, 1 projectile
 * et 5 items. Fichier autonome (pattern {@link HarborAlembic} /
 * {@link HarborNewItems}) — {@code Harbor.java} n'a qu'UNE ligne à appeler,
 * {@link #init()}.
 *
 * <p>C'est aussi la FAÇADE de spawn du pack : {@link #spawnUndead},
 * {@link #spawnUndeadWave} et {@link #spawnBoss} sont publics et sans
 * condition d'heure ni de cap, pour que la lune de sang
 * ({@code game/OceanEvents}, chantier voisin, non modifié ici) et le futur raid
 * pirate puissent réutiliser ces mobs sans dépendre du spawner naturel.</p>
 */
public final class HarborUndead {

    private HarborUndead() {}

    // ── mobs ──────────────────────────────────────────────────────────

    public static final EntityType<CorsairDrownedEntity> CORSAIR_DROWNED =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "corsair_drowned"),
                    EntityType.Builder.create(CorsairDrownedEntity::new, SpawnGroup.MONSTER)
                            .dimensions(0.6f, 1.95f).maxTrackingRange(8).build());

    public static final EntityType<CrewSkeletonEntity> CREW_SKELETON =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "crew_skeleton"),
                    EntityType.Builder.create(CrewSkeletonEntity::new, SpawnGroup.MONSTER)
                            .dimensions(0.6f, 1.99f).maxTrackingRange(8).build());

    public static final EntityType<CannoneerSkeletonEntity> CANNONEER_SKELETON =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "cannoneer_skeleton"),
                    EntityType.Builder.create(CannoneerSkeletonEntity::new, SpawnGroup.MONSTER)
                            .dimensions(0.7f, 1.99f).maxTrackingRange(10).build());

    public static final EntityType<ReefWitchEntity> REEF_WITCH =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "reef_witch"),
                    EntityType.Builder.create(ReefWitchEntity::new, SpawnGroup.MONSTER)
                            .dimensions(0.6f, 1.95f).maxTrackingRange(10).build());

    public static final EntityType<IceWalkerEntity> ICE_WALKER =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "ice_walker"),
                    EntityType.Builder.create(IceWalkerEntity::new, SpawnGroup.MONSTER)
                            .dimensions(0.6f, 1.95f).maxTrackingRange(10).build());

    public static final EntityType<AlliedSkeletonEntity> ALLIED_SKELETON =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "allied_skeleton"),
                    EntityType.Builder.create(AlliedSkeletonEntity::new, SpawnGroup.MISC)
                            .dimensions(0.6f, 1.99f).maxTrackingRange(8).build());

    // ── mini-boss ─────────────────────────────────────────────────────

    public static final EntityType<SkeletonKingEntity> SKELETON_KING =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "skeleton_king"),
                    EntityType.Builder.create(SkeletonKingEntity::new, SpawnGroup.MONSTER)
                            .dimensions(1.1f, 2.8f).maxTrackingRange(16).build());

    public static final EntityType<ZombieKingEntity> ZOMBIE_KING =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "zombie_king"),
                    EntityType.Builder.create(ZombieKingEntity::new, SpawnGroup.MONSTER)
                            .dimensions(1.6f, 3.4f).maxTrackingRange(16).build());

    public static final EntityType<DrownedAdmiralEntity> DROWNED_ADMIRAL =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "drowned_admiral"),
                    EntityType.Builder.create(DrownedAdmiralEntity::new, SpawnGroup.MONSTER)
                            .dimensions(1.0f, 2.5f).maxTrackingRange(16).build());

    // ── projectile ────────────────────────────────────────────────────

    public static final EntityType<UndeadCannonballEntity> UNDEAD_CANNONBALL =
            Registry.register(Registries.ENTITY_TYPE, Identifier.of(Harbor.MOD_ID, "undead_cannonball"),
                    EntityType.Builder.<UndeadCannonballEntity>create(UndeadCannonballEntity::new, SpawnGroup.MISC)
                            .dimensions(0.35f, 0.35f).maxTrackingRange(6).build());

    // ── items ─────────────────────────────────────────────────────────

    /** l'invocateur d'alliés (drop rare de la sorcière, ou craft cher). */
    public static Item NECROMANCER_LANTERN;
    /** l'item rituel : réveille un des trois rois. */
    public static Item RITUAL_BONE;
    /** trophées exclusifs des mini-boss. */
    public static Item SKELETON_KING_CROWN, ZOMBIE_KING_CROWN, ADMIRAL_TRICORNE;

    public static void init() {
        // ── attributs ─────────────────────────────────────────────────
        FabricDefaultAttributeRegistry.register(CORSAIR_DROWNED, CorsairDrownedEntity.createCorsairAttributes());
        FabricDefaultAttributeRegistry.register(CREW_SKELETON, CrewSkeletonEntity.createCrewSkeletonAttributes());
        FabricDefaultAttributeRegistry.register(CANNONEER_SKELETON, CannoneerSkeletonEntity.createCannoneerAttributes());
        FabricDefaultAttributeRegistry.register(REEF_WITCH, ReefWitchEntity.createReefWitchAttributes());
        FabricDefaultAttributeRegistry.register(ICE_WALKER, IceWalkerEntity.createIceWalkerAttributes());
        FabricDefaultAttributeRegistry.register(ALLIED_SKELETON, AlliedSkeletonEntity.createAlliedSkeletonAttributes());
        FabricDefaultAttributeRegistry.register(SKELETON_KING, SkeletonKingEntity.createSkeletonKingAttributes());
        FabricDefaultAttributeRegistry.register(ZOMBIE_KING, ZombieKingEntity.createZombieKingAttributes());
        FabricDefaultAttributeRegistry.register(DROWNED_ADMIRAL, DrownedAdmiralEntity.createDrownedAdmiralAttributes());

        // ── items ─────────────────────────────────────────────────────
        NECROMANCER_LANTERN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "necromancer_lantern"),
                new gg.echelon.harbor.item.NecromancerLanternItem(new Item.Settings()
                        .maxCount(1).rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        RITUAL_BONE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "ritual_bone"),
                new gg.echelon.harbor.item.RitualBoneItem(new Item.Settings()
                        .maxCount(4).rarity(Rarity.RARE)));

        SKELETON_KING_CROWN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "skeleton_king_crown"),
                new Item(new Item.Settings().maxCount(1).rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        ZOMBIE_KING_CROWN = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "zombie_king_crown"),
                new Item(new Item.Settings().maxCount(1).rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        ADMIRAL_TRICORNE = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "admiral_tricorne"),
                new Item(new Item.Settings().maxCount(1).rarity(Rarity.EPIC)
                        .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true)));

        // onglet créatif Harbor existant (pattern HarborNewItems : on n'édite
        // pas le builder de HarborBlocks, fichier partagé sous pression)
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(NECROMANCER_LANTERN);
            entries.add(RITUAL_BONE);
            entries.add(SKELETON_KING_CROWN);
            entries.add(ZOMBIE_KING_CROWN);
            entries.add(ADMIRAL_TRICORNE);
        });

        HarborUndeadSpawner.init();   // spawns naturels nocturnes + caps locaux
    }

    // ════════════════════════════════════════════════════════════════
    //  FAÇADE DE SPAWN — utilisable par la lune de sang / le raid pirate
    // ════════════════════════════════════════════════════════════════

    /** pose un mort-vivant du pack à une position précise (aucun cap appliqué). */
    public static Entity spawnUndead(ServerWorld world, EntityType<?> type, double x, double y, double z) {
        return HarborUndeadSpawner.spawnAt(world, type, x, y, z);
    }

    /**
     * VAGUE mixte autour d'une position (lune de sang) : composition pondérée
     * corsaires / squelettes, un canonnier tous les 4, une sorcière au-delà de 6.
     * Aucun cap n'est appliqué ici — c'est l'appelant (l'événement) qui décide
     * de la taille de la vague et de sa fréquence.
     */
    public static int spawnUndeadWave(ServerWorld world, double cx, double cy, double cz, int count) {
        int done = 0;
        for (int i = 0; i < count; i++) {
            EntityType<?> type;
            if (i == 6) type = REEF_WITCH;
            else if (i % 4 == 3) type = CANNONEER_SKELETON;
            else if (i % 2 == 0) type = CORSAIR_DROWNED;
            else type = CREW_SKELETON;
            double a = world.random.nextDouble() * Math.PI * 2;
            double r = 6 + world.random.nextDouble() * 12;
            if (spawnUndead(world, type, cx + Math.cos(a) * r, cy, cz + Math.sin(a) * r) != null) done++;
        }
        return done;
    }

    /** réveille un mini-boss ({@code which} : 0 = squelette, 1 = zombie, 2 = amiral). */
    public static UndeadBossEntity spawnBoss(ServerWorld world, BlockPos pos, int which) {
        EntityType<? extends UndeadBossEntity> type = switch (which) {
            case 0 -> SKELETON_KING;
            case 1 -> ZOMBIE_KING;
            default -> DROWNED_ADMIRAL;
        };
        UndeadBossEntity boss = type.create(world);
        if (boss == null) return null;
        boss.refreshPositionAndAngles(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                world.random.nextFloat() * 360f, 0);
        world.spawnEntity(boss);
        return boss;
    }
}
