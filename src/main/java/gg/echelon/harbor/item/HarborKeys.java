package gg.echelon.harbor.item;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;

/**
 * CLÉ ROUILLÉE — la seule chose qui ouvre un {@code baril verrouillé}
 * (variante 10 de {@link gg.echelon.harbor.entity.DriftEntity}).
 *
 * <p>Enregistrée à part de {@code HarborBlocks} / {@code HarborNewItems}
 * (fichiers partagés sous pression) : un fichier, un item, un point d'entrée.
 * Sources : butin rare des caisses ({@code Crates}), butin rare des débris
 * ordinaires (~4 %, cf. {@code DriftEntity.loot}) et craft cher.</p>
 */
public final class HarborKeys {

    /** clé rouillée : consommée à l'ouverture d'un baril verrouillé. */
    public static Item RUSTY_KEY;

    private HarborKeys() {}

    public static void init() {
        RUSTY_KEY = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "rusty_key"),
                new Item(new Item.Settings().maxCount(16).rarity(Rarity.RARE)));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(e -> e.add(RUSTY_KEY));
    }

    /** vrai si le joueur porte au moins une clé (créatif : toujours vrai). */
    public static boolean has(PlayerEntity pl) {
        if (pl.isCreative()) return true;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            if (pl.getInventory().getStack(i).isOf(RUSTY_KEY)) return true;
        }
        return false;
    }

    /** retire UNE clé de l'inventaire ; rend faux s'il n'y en avait pas (créatif : gratuit). */
    public static boolean consume(PlayerEntity pl) {
        if (pl.isCreative()) return true;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            ItemStack s = pl.getInventory().getStack(i);
            if (s.isOf(RUSTY_KEY)) { s.decrement(1); return true; }
        }
        return false;
    }
}
