package gg.echelon.harbor;

import gg.echelon.harbor.entity.SubmarineEntity;
import gg.echelon.harbor.game.Pressure;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

/**
 * SOUS-MARIN + PRESSION : point d'entrée unique.
 * Un seul appel à {@link #init()} dans Harbor.onInitialize() câble tout
 * (entité, item, événements de dégâts, système de pression + payload).
 */
public final class HarborSubmarine {

    public static EntityType<SubmarineEntity> SUBMARINE;
    public static Item SUBMARINE_ITEM;

    private HarborSubmarine() {}

    public static void init() {
        SUBMARINE = Registry.register(Registries.ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "submarine"),
                EntityType.Builder.create(SubmarineEntity::new, SpawnGroup.MISC)
                        .dimensions(1.6f, 1.4f).maxTrackingRange(10).build());

        SUBMARINE_ITEM = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "submarine"),
                new gg.echelon.harbor.item.SubmarineItem(
                        new Item.Settings().maxCount(1)));

        // la coque encaisse À LA PLACE du pilote (requins, mines, boulets…)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity pl)) return true;
            if (!(pl.getVehicle() instanceof SubmarineEntity sub)) return true;
            boolean absorbable = source.isIn(DamageTypeTags.IS_EXPLOSION)
                    || source.isIn(DamageTypeTags.IS_PROJECTILE)
                    || source.getAttacker() instanceof LivingEntity;
            if (!absorbable) return true;
            sub.damageHull(amount);
            return false;
        });

        Pressure.init();
    }
}
