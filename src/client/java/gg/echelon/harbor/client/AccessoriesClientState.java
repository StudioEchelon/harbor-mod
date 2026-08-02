package gg.echelon.harbor.client;

import gg.echelon.harbor.network.AccessoriesDataPayload;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

/**
 * Miroir client de l'équipement d'accessoires. Deux usages :
 * <ul>
 *   <li>le port des LUNETTES DE PLONGÉE, car la dissipation du fog sous-marin
 *       est un effet de RENDU, donc strictement client ({@code GogglesFogMixin}
 *       le lit à chaque frame) ;</li>
 *   <li>les 5 emplacements, pour les afficher dans l'inventaire survie
 *       ({@code InventoryScreenMixin}).</li>
 * </ul>
 *
 * <p>Alimenté par {@link AccessoriesDataPayload}, poussé par le serveur à la
 * connexion et après chaque équipement/retrait.</p>
 *
 * <p><b>Lecture seule.</b> Ce miroir n'est JAMAIS une source de vérité : il ne
 * sert qu'à dessiner. Tout équipement/retrait passe par
 * {@code AccessoryActionPayload} et c'est le serveur qui tranche, puis
 * re-pousse le payload qui rafraîchit ce miroir. Aucun {@code ItemStack} n'est
 * déplacé ici, donc aucune duplication possible.</p>
 */
public final class AccessoriesClientState {

    private AccessoriesClientState() {}

    /** id d'effet des lunettes (miroir de {@code Accessories.Effect.LUNETTES}). */
    private static final String GOGGLES_ID = "lunettes_plongee";

    /** id de la lunette d'inspection (miroir de {@code Accessories.Effect.LUNETTE_INSPECTION}) :
     *  le WAILA la lit pour enrichir le panneau, c'est donc aussi du pur rendu. */
    private static final String INSPECT_ID = "lunette_inspection";

    /** miroir de {@code Accessories.Slot} — amulette, gants, anneau, ceinture, cape. */
    public static final int SLOTS = 5;

    private static volatile boolean goggles;
    private static volatile boolean inspect;

    /** stacks d'affichage résolus À LA RÉCEPTION, jamais dans la boucle de rendu. */
    private static final ItemStack[] EQUIPPED = new ItemStack[SLOTS];

    static { java.util.Arrays.fill(EQUIPPED, ItemStack.EMPTY); }

    public static void apply(AccessoriesDataPayload p) {
        boolean g = false, ins = false;
        for (String s : p.equipped()) {
            if (GOGGLES_ID.equals(s)) g = true;
            else if (INSPECT_ID.equals(s)) ins = true;
        }
        goggles = g;
        inspect = ins;
        for (int i = 0; i < SLOTS; i++) {
            String id = i < p.equipped().length ? p.equipped()[i] : "";
            EQUIPPED[i] = stackOf(id);
        }
    }

    private static ItemStack stackOf(String id) {
        if (id == null || id.isEmpty()) return ItemStack.EMPTY;
        Item item = Registries.ITEM.get(Identifier.of("harbor", id));
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    /** accessoire porté dans l'emplacement {@code i}, {@link ItemStack#EMPTY} si vide. */
    public static ItemStack equipped(int i) {
        return i < 0 || i >= SLOTS || EQUIPPED[i] == null ? ItemStack.EMPTY : EQUIPPED[i];
    }

    /** true tant que le joueur porte les lunettes de plongée. */
    public static boolean goggles() { return goggles; }

    /** true tant que le joueur porte la lunette d'inspection (WAILA enrichi). */
    public static boolean inspect() { return inspect; }

    /** filet de sécurité : déconnexion / changement de serveur. */
    public static void clear() {
        goggles = false;
        inspect = false;
        java.util.Arrays.fill(EQUIPPED, ItemStack.EMPTY);
    }
}
