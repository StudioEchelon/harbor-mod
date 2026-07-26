package gg.echelon.harbor;

import gg.echelon.harbor.entity.MuncherFishEntity;
import gg.echelon.harbor.entity.SeagullEntity;
import gg.echelon.harbor.game.Raiders;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

/**
 * PILLEURS (mouette + poisson-glouton) : point d'entrée unique.
 * Un seul appel à {@link #init()} dans Harbor.onInitialize() câble tout
 * (entités, attributs, boucle de spawn Raiders) — même modèle que HarborSubmarine.
 */
public final class HarborRaiders {

    public static EntityType<SeagullEntity> SEAGULL;
    public static EntityType<MuncherFishEntity> MUNCHER;

    private HarborRaiders() {}

    public static void init() {
        SEAGULL = Registry.register(Registries.ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "seagull"),
                EntityType.Builder.create(SeagullEntity::new, SpawnGroup.CREATURE)
                        .dimensions(0.6f, 0.5f).maxTrackingRange(10).build());

        MUNCHER = Registry.register(Registries.ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "muncher_fish"),
                EntityType.Builder.create(MuncherFishEntity::new, SpawnGroup.WATER_CREATURE)
                        .dimensions(0.8f, 0.5f).maxTrackingRange(8).build());

        FabricDefaultAttributeRegistry.register(SEAGULL, SeagullEntity.createSeagullAttributes());
        FabricDefaultAttributeRegistry.register(MUNCHER, FishEntity.createFishAttributes());

        Raiders.init();
    }
}
