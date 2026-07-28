package gg.echelon.harbor;

import gg.echelon.harbor.game.Accessories;
import gg.echelon.harbor.item.AccessoryItem;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * LES 17 ACCESSOIRES — enregistrement des items du système Baubles/Curios
 * ({@link Accessories}). Un item par {@link Accessories.Effect}, tous
 * {@code maxCount(1)} : un accessoire ne s'empile pas (un seul par emplacement,
 * une pile serait un piège d'inventaire).
 *
 * <p>Rareté : les 10 amulettes de loot passent en {@link Rarity#RARE} (nom
 * cyan, elles ne tombent qu'à {@value Accessories#LOOT_CHANCE} dans les coffres
 * de donjon), les items craftables en {@link Rarity#UNCOMMON}.</p>
 *
 * <p>Câblage : {@code Harbor.onInitialize → HarborAccessories.init()}.</p>
 */
public final class HarborAccessories {

    private HarborAccessories() {}

    public static void init() {
        for (Accessories.Effect eff : Accessories.Effect.values()) {
            Item.Settings settings = new Item.Settings()
                    .maxCount(1)
                    .rarity(eff.lootable ? Rarity.RARE : Rarity.UNCOMMON);
            // les 10 amulettes de loot rare scintillent en violet « prestige »
            if (eff.lootable) gg.echelon.harbor.item.HarborGlint.tint(settings,
                    gg.echelon.harbor.item.HarborGlint.PRESTIGE);
            Item item = new AccessoryItem(eff, settings);
            Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, eff.id), item);
            Accessories.ITEMS.put(eff, item);
        }

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            for (Item i : Accessories.ITEMS.values()) entries.add(i);
        });

        Accessories.init();
    }
}
