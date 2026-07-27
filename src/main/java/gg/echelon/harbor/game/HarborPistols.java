package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.entity.InkBombEntity;
import gg.echelon.harbor.item.HarborPistolItem;
import gg.echelon.harbor.item.InkBombItem;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * LES 4 PISTOLETS À MUNITION SPÉCIALE + LA BOMBE DE CALAMAR.
 *
 * <p>Tous héritent de {@link gg.echelon.harbor.item.PirateGunItem} : le schéma de
 * contrôle (clic gauche viser / clic droit tirer / R recharger), le HUD de
 * chargeur, le tooltip d'arme à feu et la visée client marchent donc
 * automatiquement — seul le PROJECTILE diffère
 * ({@link gg.echelon.harbor.item.HarborPistolItem}).</p>
 *
 * <p>Munitions cohérentes avec l'existant : {@code light_bullets} pour les
 * pistolets rapides, {@code heavy_bullets} pour le harpon et l'incendiaire.</p>
 */
public final class HarborPistols {

    private HarborPistols() {}

    public static Item LEAD_PISTOL, HARPOON_PISTOL, VENOM_PISTOL, INCENDIARY_PISTOL;
    public static Item SQUID_BOMB;

    /** projectile de la bombe de calamar (rendu client : FlyingItemEntityRenderer). */
    public static EntityType<InkBombEntity> INK_BOMB_ENTITY;

    public static void init() {
        // (spread°, portée, dégâts, cooldown, recul, chargeur, reload ticks)
        LEAD_PISTOL = register("lead_pistol", new HarborPistolItem(
                new Item.Settings().maxCount(1),
                HarborPistolItem.Kind.LEAD, 1.3f, 26, 7f, 15, 0.12f, 8, 30)
                .withAds(0.30f, 0.16f)
                .withAmmo(() -> HarborBlocks.LIGHT_BULLETS));

        HARPOON_PISTOL = register("harpoon_pistol", new HarborPistolItem(
                new Item.Settings().maxCount(1).rarity(Rarity.UNCOMMON),
                HarborPistolItem.Kind.HARPOON, 1.0f, 14, 5f, 40, 0.08f, 2, 44)
                .withAds(0.20f, 0.12f)
                .withAmmo(() -> HarborBlocks.HEAVY_BULLETS));

        VENOM_PISTOL = register("venom_pistol", new HarborPistolItem(
                new Item.Settings().maxCount(1).rarity(Rarity.UNCOMMON),
                HarborPistolItem.Kind.VENOM, 2.0f, 22, 2.5f, 22, 0.05f, 5, 36)
                .withAds(0.25f, 0.14f)
                .withAmmo(() -> HarborBlocks.LIGHT_BULLETS));

        INCENDIARY_PISTOL = register("incendiary_pistol", new HarborPistolItem(
                new Item.Settings().maxCount(1).rarity(Rarity.RARE),
                HarborPistolItem.Kind.INCENDIARY, 1.8f, 20, 4f, 28, 0.14f, 4, 40)
                .withAds(0.30f, 0.14f)
                .withAmmo(() -> HarborBlocks.HEAVY_BULLETS));

        SQUID_BOMB = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "squid_bomb"),
                new InkBombItem(new Item.Settings().maxCount(16)));

        INK_BOMB_ENTITY = Registry.register(Registries.ENTITY_TYPE,
                Identifier.of(Harbor.MOD_ID, "ink_bomb"),
                EntityType.Builder.<InkBombEntity>create(InkBombEntity::new, SpawnGroup.MISC)
                        .dimensions(0.25f, 0.25f)
                        .maxTrackingRange(4).trackingTickInterval(10).build());

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(LEAD_PISTOL);
            entries.add(HARPOON_PISTOL);
            entries.add(VENOM_PISTOL);
            entries.add(INCENDIARY_PISTOL);
            entries.add(SQUID_BOMB);
        });
    }

    /** {@code withAds}/{@code withAmmo} renvoient le type parent — on enregistre en Item. */
    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }
}
