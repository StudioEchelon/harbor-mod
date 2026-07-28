package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * CATALOGUE D'OBJETS du panneau wiki — la liste plate de TOUT ce qui existe
 * (vanilla + Harbor), l'équivalent de la colonne d'items de JEI.
 *
 * <h2>Pourquoi une seconde source que {@link WikiRecipes}</h2>
 * <p>{@link WikiRecipes#items} ne contient que les <b>résultats de recettes</b> :
 * c'est le bon index pour « quoi fabriquer », mais un navigateur d'objets doit
 * aussi montrer ce qui ne se craft pas (minerais, mobs drops, œufs, bannières,
 * les blocs Harbor posés par la génération…). Ici on balaie donc
 * {@link Registries#ITEM} — la seule liste exhaustive et, comme pour les
 * recettes, <b>entièrement générique</b> : un nouvel item enregistré par le mod
 * apparaît sans une ligne de plus.</p>
 *
 * <h2>Coût</h2>
 * <p>Un balayage unique (~1 400 items) : 1 {@link ItemStack} et 1 chaîne repliée
 * par item, puis plus rien. Construit paresseusement au premier affichage du
 * panneau et mémorisé statiquement ; invalidé seulement si la <b>langue</b>
 * change (les noms affichés — donc la recherche — en dépendent). Le rendu ne
 * refait jamais ce travail : filtrer = un {@code contains} sur un tableau déjà
 * replié, zéro allocation par frame.</p>
 */
public final class WikiItemIndex {

    private static WikiItemIndex cache;
    private static String cacheLang;
    private static final WikiItemIndex EMPTY = new WikiItemIndex(List.of(), new String[0], new boolean[0]);

    /** tous les objets du jeu, Harbor d'abord puis A→Z. */
    public final List<ItemStack> items;
    /** nom + identifiant repliés (minuscule, sans accents), parallèle à {@link #items}. */
    public final String[] folded;
    /** vrai si l'objet vient du namespace {@code harbor}, parallèle à {@link #items}. */
    public final boolean[] harbor;

    private WikiItemIndex(List<ItemStack> items, String[] folded, boolean[] harbor) {
        this.items = items;
        this.folded = folded;
        this.harbor = harbor;
    }

    /**
     * Le catalogue courant. Appelable sans risque à chaque frame : le cas nominal
     * est une comparaison de chaîne de langue.
     */
    public static WikiItemIndex get() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return EMPTY;
        String lang = mc.options == null ? "en_us" : mc.options.language;
        if (cache != null && lang.equals(cacheLang)) return cache;
        WikiItemIndex w;
        try {
            w = build();
        } catch (Throwable t) {
            // un catalogue vide vaut mieux qu'un inventaire qui plante : le
            // panneau affichera « aucun objet » et reste refermable.
            gg.echelon.harbor.Harbor.LOGGER.warn("[wiki] catalogue d'objets indisponible", t);
            w = EMPTY;
        }
        cache = w;
        cacheLang = lang;
        return w;
    }

    public int size() { return items.size(); }

    private static WikiItemIndex build() {
        List<ItemStack> list = new ArrayList<>(1500);
        for (Item item : Registries.ITEM) {
            if (item == Items.AIR) continue;
            ItemStack s = item.getDefaultStack();
            if (s == null || s.isEmpty()) continue;
            list.add(s);
        }
        // même ordre que WikiRecipes : les objets du mod remontent en tête, le
        // reste en alphabétique — l'utilisateur trouve « ses » objets d'abord.
        list.sort(Comparator
                .comparingInt((ItemStack s) -> isHarbor(s) ? 0 : 1)
                .thenComparing(s -> s.getName().getString(), String.CASE_INSENSITIVE_ORDER));

        int n = list.size();
        String[] folded = new String[n];
        boolean[] harbor = new boolean[n];
        for (int i = 0; i < n; i++) {
            ItemStack s = list.get(i);
            var id = Registries.ITEM.getId(s.getItem());
            folded[i] = WikiRecipes.fold(s.getName().getString() + " " + id.getPath());
            harbor[i] = isHarbor(s);
        }
        return new WikiItemIndex(list, folded, harbor);
    }

    private static boolean isHarbor(ItemStack s) {
        return Registries.ITEM.getId(s.getItem()).getNamespace().equals("harbor");
    }
}
