package gg.echelon.harbor.client.tooltip;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborChests;
import gg.echelon.harbor.HarborHub;
import gg.echelon.harbor.game.HarborLadders;
import gg.echelon.harbor.game.HarborWeapons;
import gg.echelon.harbor.HarborOres;
import gg.echelon.harbor.HarborSpikes;
import gg.echelon.harbor.HarborSubmarine;
import gg.echelon.harbor.game.BuildTool;
import net.minecraft.item.tooltip.TooltipData;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Registre déclaratif des « fiches d'action » : pour un item Harbor donné,
 * la séquence visuelle à afficher dans le tooltip (glyphes souris/touches,
 * flèches animées, icônes d'items…) — le tooltip MONTRE quoi faire.
 *
 * Ajout d'une fiche = un appel à {@code put(...)} dans {@link #build()}.
 * Le rendu est fait par {@link ActionTooltipComponent}.
 */
public final class TooltipActions {

    // ── modèle : Fiche → Étapes → Tokens ─────────────────────────────

    /** nature d'un token de séquence. */
    public enum Kind {
        ITEM,             // icône d'un vrai ItemStack
        MOUSE_LEFT,       // souris, bouton gauche surligné (pulse « clic »)
        MOUSE_RIGHT,      // souris, bouton droit surligné (pulse « clic »)
        MOUSE_HOLD_RIGHT, // souris, bouton droit maintenu (allumé en continu)
        WHEEL,            // souris, molette surlignée
        KEY,              // keycap avec label (« SHIFT »…)
        ARROW,            // flèche → pointillés défilants
        PLUS,             // petit « + » (combo touche+clic)
        TEXT,             // libellé i18n court
        HEARTS,           // n cœurs de dégâts
        CHEVRONS,         // chevrons ↑ (vitesse de montée ×n)
        GAUGE,            // jauge de maintien qui se remplit en boucle
        SLOTS             // mini-grille de slots (contenu d'un coffre)
    }

    /** un élément de la séquence : glyphe, icône ou libellé. */
    public record Token(Kind kind, ItemStack stack, String arg, int n) {
        public static Token item(ItemStack s)   { return new Token(Kind.ITEM, s, null, 0); }
        public static Token item(Item i)        { return item(new ItemStack(i)); }
        public static Token mouseLeft()         { return new Token(Kind.MOUSE_LEFT, null, null, 0); }
        public static Token mouseRight()        { return new Token(Kind.MOUSE_RIGHT, null, null, 0); }
        public static Token mouseHoldRight()    { return new Token(Kind.MOUSE_HOLD_RIGHT, null, null, 0); }
        public static Token wheel()             { return new Token(Kind.WHEEL, null, null, 0); }
        public static Token key(String label)   { return new Token(Kind.KEY, null, label, 0); }
        public static Token arrow()             { return new Token(Kind.ARROW, null, null, 0); }
        public static Token plus()              { return new Token(Kind.PLUS, null, null, 0); }
        public static Token text(String key)    { return new Token(Kind.TEXT, null, key, 0); }
        public static Token hearts(int n)       { return new Token(Kind.HEARTS, null, null, n); }
        public static Token chevrons(int n)     { return new Token(Kind.CHEVRONS, null, null, n); }
        public static Token gauge()             { return new Token(Kind.GAUGE, null, null, 0); }
        public static Token slots()             { return new Token(Kind.SLOTS, null, null, 0); }
    }

    /** une ligne de la fiche : libellé court + séquence de tokens. */
    public record Etape(String labelKey, List<Token> tokens) {
        public static Etape of(String labelKey, Token... tokens) {
            return new Etape(labelKey, List.of(tokens));
        }
    }

    /** la fiche complète d'un item (une ou plusieurs étapes numérotées). */
    public record Fiche(List<Etape> etapes) {
        public static Fiche of(Etape... etapes) { return new Fiche(List.of(etapes)); }
    }

    /** TooltipData porteur, pour le pipeline vanilla (TooltipComponentCallback). */
    public record FicheData(Fiche fiche) implements TooltipData {}

    // ── registre (construit paresseusement : les items doivent exister) ──

    private static Map<Item, Fiche> MAP;

    private TooltipActions() {}

    /** fiche de cet item, ou null. */
    public static Fiche get(Item item) {
        if (MAP == null) build();
        return MAP.get(item);
    }

    private static void put(Item item, Fiche fiche) {
        if (item != null) MAP.put(item, fiche);
    }

    private static void build() {
        MAP = new HashMap<>();

        // crochet de raft : maintenir clic droit (jauge) → relâcher → la caisse arrive
        put(HarborBlocks.RAFT_HOOK, Fiche.of(
                Etape.of("harbor.fiche.hold", Token.mouseHoldRight(), Token.gauge()),
                Etape.of("harbor.fiche.release", Token.mouseRight(), Token.arrow(),
                        Token.item(HarborBlocks.CRATE_ITEM))));

        // baguette de construction : G = pos1, D = pos2, Maj+D = menu
        put(BuildTool.WAND, Fiche.of(
                Etape.of("harbor.fiche.pos1", Token.mouseLeft()),
                Etape.of("harbor.fiche.pos2", Token.mouseRight()),
                Etape.of("harbor.fiche.menu", Token.key("SHIFT"), Token.plus(), Token.mouseRight())));

        // boussole du hub : clic droit = menu des raccourcis
        put(HarborHub.HUB_COMPASS, Fiche.of(
                Etape.of("harbor.fiche.shortcuts", Token.mouseRight(), Token.arrow(), Token.slots())));

        // ordinateur : posé + relié → débloque la boutique et l'HDV
        put(HarborBlocks.COMPUTER_ITEM, Fiche.of(
                Etape.of("harbor.fiche.computer_place", Token.item(HarborBlocks.COMPUTER_ITEM), Token.mouseRight()),
                Etape.of("harbor.fiche.computer_unlock", Token.arrow(), Token.text("harbor.fiche.shop_hdv"))));

        // échelles : poser, puis montée accélérée (chevrons ×1/×2/×3)
        ladder(HarborLadders.IRON_LADDER_ITEM, 1);
        ladder(HarborLadders.GOLD_LADDER_ITEM, 2);
        ladder(HarborLadders.DIAMOND_LADDER_ITEM, 3);

        // coffres (soute/cale/armateur + coffres-minerais) : clic droit = ouvrir
        chest(HarborChests.CARGO_CHEST_ITEM);
        chest(HarborChests.HOLD_CHEST_ITEM);
        chest(HarborChests.SHIPOWNER_CHEST_ITEM);
        for (Item it : HarborChests.ORE_CHEST_ITEMS) chest(it);

        // pointes : dégâts au contact, en cœurs selon le palier
        for (int i = 0; i < HarborSpikes.SPIKE_ITEMS.length; i++) {
            put(HarborSpikes.SPIKE_ITEMS[i], Fiche.of(
                    Etape.of("harbor.fiche.damage",
                            Token.hearts(Math.round(HarborSpikes.SPIKE_DAMAGE[i] / 2f)))));
        }

        // sous-marin : clic droit sur l'eau = déployer
        put(HarborSubmarine.SUBMARINE_ITEM, Fiche.of(
                Etape.of("harbor.fiche.deploy", Token.mouseRight(), Token.arrow(),
                        Token.item(HarborSubmarine.SUBMARINE_ITEM))));

        // armures gemmes : porter les 4 pièces → bonus de set actif
        for (HarborOres.OreSet set : HarborOres.SETS) {
            Fiche f = Fiche.of(Etape.of("harbor.fiche.setbonus",
                    Token.item(set.helmet()), Token.item(set.chestplate()),
                    Token.item(set.leggings()), Token.item(set.boots()),
                    Token.arrow(), Token.text("harbor.fiche.setbonus.on")));
            put(set.helmet(), f);
            put(set.chestplate(), f);
            put(set.leggings(), f);
            put(set.boots(), f);
        }

        // armes de mêlée : clic gauche = spam-click plein dégât, clic droit = capacité unique
        weapon(HarborWeapons.LONGSWORD, "harbor.weapon.longsword.ability");
        weapon(HarborWeapons.RAPIER, "harbor.weapon.rapier.ability");
        weapon(HarborWeapons.DAGGER, "harbor.weapon.dagger.ability");
        weapon(HarborWeapons.BATTLEAXE, "harbor.weapon.battleaxe.ability");
        weapon(HarborWeapons.LANCE, "harbor.weapon.lance.ability");

        // clé de caisse : combiner avec la caisse pour ouvrir
        put(HarborBlocks.CRATE_KEY, Fiche.of(
                Etape.of("harbor.fiche.open", Token.item(HarborBlocks.CRATE_KEY), Token.plus(),
                        Token.item(HarborBlocks.CRATE_ITEM), Token.arrow(), Token.slots())));
    }

    private static void ladder(Item item, int speed) {
        put(item, Fiche.of(
                Etape.of("harbor.fiche.place", Token.mouseRight()),
                Etape.of("harbor.fiche.climb", Token.chevrons(speed))));
    }

    /** fiche d'arme : clic gauche = spam plein dégât, clic droit = capacité (libellé i18n). */
    private static void weapon(Item item, String abilityKey) {
        put(item, Fiche.of(
                Etape.of("harbor.fiche.spam", Token.mouseLeft(), Token.arrow(),
                        Token.text("harbor.fiche.fulldamage")),
                Etape.of("harbor.fiche.ability", Token.mouseRight(), Token.arrow(),
                        Token.text(abilityKey))));
    }

    private static void chest(Item item) {
        put(item, Fiche.of(
                Etape.of("harbor.fiche.open", Token.mouseRight(), Token.arrow(), Token.slots())));
    }

    /** vrai s'il existe une fiche pour ce stack. */
    public static boolean has(ItemStack stack) { return get(stack.getItem()) != null; }
}
