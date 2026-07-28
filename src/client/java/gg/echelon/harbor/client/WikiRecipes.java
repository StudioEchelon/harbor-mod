package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.ToolItem;
import net.minecraft.recipe.AbstractCookingRecipe;
import net.minecraft.recipe.BlastingRecipe;
import net.minecraft.recipe.CampfireCookingRecipe;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.recipe.Ingredient;
import net.minecraft.recipe.Recipe;
import net.minecraft.recipe.RecipeEntry;
import net.minecraft.recipe.RecipeManager;
import net.minecraft.recipe.ShapedRecipe;
import net.minecraft.recipe.SmithingRecipe;
import net.minecraft.recipe.SmokingRecipe;
import net.minecraft.recipe.StonecuttingRecipe;
import net.minecraft.registry.Registries;

import java.lang.ref.WeakReference;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * CATALOGUE DE RECETTES du wiki — l'index qui alimente le navigateur de crafts
 * de {@link WikiScreen}.
 *
 * <h2>D'où viennent les recettes</h2>
 * <p>Elles sont lues sur le <b>gestionnaire de recettes du client</b> :
 * {@code MinecraftClient.getInstance().world.getRecipeManager().values()} qui
 * rend une {@code Collection<RecipeEntry<?>>}. C'est la seule source correcte :
 * elle contient les recettes vanilla <i>et</i> celles du mod, les tags y sont
 * déjà résolus par le serveur, et le contenu est exactement ce que le serveur
 * acceptera. Lire les JSON de {@code data/harbor/recipe/} donnerait un catalogue
 * partiel (pas de vanilla) et faux (tags non résolus).</p>
 *
 * <h2>Aplatissement</h2>
 * <p>Chaque {@code Recipe<?>} est convertie <b>une fois</b> en {@link Shown} :
 * une grille de cases, chaque case portant directement le tableau des
 * {@link ItemStack} acceptables ({@code Ingredient.getMatchingStacks()}). Le
 * rendu ne touche donc plus jamais à l'API recette — pas de chaîne de
 * {@code instanceof}, pas d'appel à {@code getMatchingStacks()} par frame, zéro
 * allocation au survol ou au défilement.</p>
 *
 * <h2>Coût de construction</h2>
 * <p>Un seul balayage des ~1 700 recettes (vanilla + les ~350 du mod ; le
 * catalogue est ENTIÈREMENT générique — aucune liste figée d'items, tout ce que
 * le {@code RecipeManager} sert apparaît, donc un nouveau JSON dans
 * {@code data/harbor/recipe/} suffit pour qu'il s'affiche). Pour
 * chacune : 1 entrée dans {@link #byResult}, et 1 entrée dans
 * {@link #byIngredient} par item distinct consommé (dédoublonné par un
 * {@code Set} réutilisé). Les deux index sont donc bâtis dans la même passe.
 * Construit paresseusement à la première ouverture de la section CRAFTS, puis
 * mémorisé statiquement, et invalidé seulement si l'identité du
 * {@code RecipeManager} change (changement de monde / rechargement de
 * datapack).</p>
 *
 * <h2>Limite connue</h2>
 * <p>{@code SmithingRecipe.getIngredients()} rend la liste vide par défaut en
 * 1.21.1 (les trois ingrédients sont des champs package-private). Ils sont donc
 * reconstruits par prédicat ({@code testTemplate/testBase/testAddition}) en
 * <b>un seul</b> balayage du registre d'items, fait pendant la construction du
 * catalogue et jamais ensuite. Les recettes de <i>trim</i>
 * ({@code smithing_trim}) n'ont pas de résultat fixe et sont écartées, comme
 * dans JEI.</p>
 */
public final class WikiRecipes {

    /** poste de travail — porte sa clé i18n. */
    public enum Kind {
        CRAFTING("crafting"),
        FURNACE("furnace"),
        BLAST("blast"),
        SMOKER("smoker"),
        CAMPFIRE("campfire"),
        STONECUTTER("stonecutter"),
        SMITHING("smithing");

        public final String key;
        Kind(String k) { this.key = "harbor.ui.wiki.craft.station." + k; }
    }

    /**
     * Une recette APLATIE, prête à dessiner.
     *
     * @param cells grille {@code cols × rows} en ligne d'abord ; chaque case
     *              porte les stacks acceptables (tableau vide = case vide).
     *              Plusieurs stacks = ingrédient à choix (tag) → la case fait
     *              défiler les variantes.
     * @param time  durée de cuisson en ticks (0 hors cuisson)
     * @param xp    expérience de cuisson (0 hors cuisson)
     */
    public record Shown(Kind kind, int cols, int rows, ItemStack[][] cells,
                        ItemStack result, float xp, int time) {}

    // ── drapeaux de catégorie, précalculés par item (filtrage = test de bit) ──
    public static final byte F_HARBOR = 1, F_GEAR = 2, F_BLOCK = 4, F_FOOD = 8, F_COOK = 16;

    private static final ItemStack[][] NO_CELLS = new ItemStack[0][];
    private static final List<Shown> NONE = List.of();

    // ── cache statique : construit une fois, invalidé sur changement de monde ──
    private static WikiRecipes cache;
    private static WeakReference<RecipeManager> cacheKey;
    private static final WikiRecipes EMPTY = new WikiRecipes();

    /** résultats craftables distincts, triés (items Harbor d'abord, puis A→Z). */
    public final List<ItemStack> items = new ArrayList<>();
    /** nom d'affichage replié (minuscule, sans accents), parallèle à {@link #items}. */
    public String[] folded = new String[0];
    /** drapeaux {@code F_*} parallèles à {@link #items}. */
    public byte[] flags = new byte[0];

    private final Map<Item, List<Shown>> byResult = new HashMap<>();
    private final Map<Item, List<Shown>> byIngredient = new HashMap<>();

    private WikiRecipes() {}

    // ══ ACCÈS ═════════════════════════════════════════════════════════════

    /**
     * Le catalogue du monde courant. Construit à la première demande, puis rendu
     * tel quel. Appelable sans risque à chaque frame : le cas nominal est une
     * comparaison d'identité.
     */
    public static WikiRecipes get() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null) return EMPTY;
        RecipeManager rm = mc.world.getRecipeManager();
        if (cache != null && cacheKey != null && cacheKey.get() == rm) return cache;
        WikiRecipes w = new WikiRecipes();
        try {
            w.build(mc, rm);
        } catch (Throwable t) {
            // un catalogue vide vaut mieux qu'un écran qui plante : le wiki
            // affichera « aucun craft » et le reste de l'écran reste utilisable.
            gg.echelon.harbor.Harbor.LOGGER.warn("[wiki] catalogue de crafts indisponible", t);
        }
        cache = w;
        cacheKey = new WeakReference<>(rm);
        return w;
    }

    public boolean isEmpty() { return items.isEmpty(); }

    /** « comment obtenir cet objet » — les recettes dont c'est le résultat. */
    public List<Shown> recipesFor(Item item) { return byResult.getOrDefault(item, NONE); }

    /** « utilisé dans » — les recettes qui consomment cet objet. */
    public List<Shown> usesOf(Item item) { return byIngredient.getOrDefault(item, NONE); }

    /** minuscule + sans accents — même repliage que la recherche d'articles. */
    public static String fold(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(c);
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    // ══ CONSTRUCTION (une seule fois) ═════════════════════════════════════

    private void build(MinecraftClient mc, RecipeManager rm) {
        var regs = mc.world.getRegistryManager();
        Set<Item> seen = new HashSet<>();            // dédoublonnage par recette, réutilisé
        List<SmithingRecipe> smithing = new ArrayList<>();

        for (RecipeEntry<?> e : rm.values()) {
            Recipe<?> r = e.value();
            if (r instanceof SmithingRecipe sm) { smithing.add(sm); continue; }

            Kind kind = kindOf(r);
            if (kind == null) continue;

            ItemStack result;
            try {
                result = r.getResult(regs);
            } catch (Throwable t) {
                continue;                            // recette exotique : on l'ignore
            }
            if (result == null || result.isEmpty()) continue;

            Shown shown = flatten(kind, r, result);
            if (shown == null) continue;
            index(shown, seen);
        }

        if (!smithing.isEmpty()) indexSmithing(smithing, regs, seen);

        // ── liste des résultats distincts + métadonnées de recherche/filtre ──
        for (Item item : byResult.keySet()) items.add(new ItemStack(item));
        items.sort(Comparator
                .comparingInt((ItemStack s) -> isHarbor(s.getItem()) ? 0 : 1)
                .thenComparing(s -> s.getName().getString(), String.CASE_INSENSITIVE_ORDER));

        folded = new String[items.size()];
        flags = new byte[items.size()];
        for (int i = 0; i < items.size(); i++) {
            ItemStack s = items.get(i);
            Item item = s.getItem();
            folded[i] = fold(s.getName().getString() + " " + Registries.ITEM.getId(item).getPath());
            byte f = 0;
            if (isHarbor(item)) f |= F_HARBOR;
            if (item instanceof ToolItem || item.getDefaultStack().isDamageable()) f |= F_GEAR;
            if (item instanceof BlockItem) f |= F_BLOCK;
            if (item.getComponents().contains(net.minecraft.component.DataComponentTypes.FOOD)) f |= F_FOOD;
            for (Shown sh : byResult.getOrDefault(item, NONE)) {
                if (sh.kind() != Kind.CRAFTING) { f |= F_COOK; break; }
            }
            flags[i] = f;
        }
    }

    private static boolean isHarbor(Item item) {
        return Registries.ITEM.getId(item).getNamespace().equals("harbor");
    }

    private static Kind kindOf(Recipe<?> r) {
        if (r instanceof CraftingRecipe) return Kind.CRAFTING;
        if (r instanceof SmokingRecipe) return Kind.SMOKER;
        if (r instanceof BlastingRecipe) return Kind.BLAST;
        if (r instanceof CampfireCookingRecipe) return Kind.CAMPFIRE;
        if (r instanceof AbstractCookingRecipe) return Kind.FURNACE;
        if (r instanceof StonecuttingRecipe) return Kind.STONECUTTER;
        return null;
    }

    /** ajoute une recette aux DEUX index dans la même passe. */
    private void index(Shown sh, Set<Item> seen) {
        byResult.computeIfAbsent(sh.result().getItem(), k -> new ArrayList<>()).add(sh);
        seen.clear();
        for (ItemStack[] cell : sh.cells()) {
            if (cell == null) continue;
            for (ItemStack s : cell) {
                Item it = s.getItem();
                if (it == Items.AIR || !seen.add(it)) continue;
                byIngredient.computeIfAbsent(it, k -> new ArrayList<>()).add(sh);
            }
        }
    }

    /**
     * Aplatit une recette en grille. Le façonné garde sa forme réelle
     * ({@code getWidth()/getHeight()}) ; l'informe est rangé en lignes de 3 ; la
     * cuisson et le tailleur de pierre tiennent sur une seule case.
     */
    private static Shown flatten(Kind kind, Recipe<?> r, ItemStack result) {
        List<Ingredient> ings = r.getIngredients();
        int cols, rows;
        if (kind == Kind.CRAFTING) {
            if (r instanceof ShapedRecipe sr) {
                cols = Math.max(1, Math.min(3, sr.getWidth()));
                rows = Math.max(1, Math.min(3, sr.getHeight()));
            } else {
                int n = Math.max(1, Math.min(9, ings.size()));
                cols = Math.min(3, n);
                rows = (n + 2) / 3;
            }
        } else {
            cols = 1;
            rows = 1;
        }
        int n = cols * rows;
        ItemStack[][] cells = n == 0 ? NO_CELLS : new ItemStack[n][];
        for (int i = 0; i < n; i++) {
            cells[i] = i < ings.size() ? stacksOf(ings.get(i)) : EMPTY_STACKS;
        }
        float xp = 0;
        int time = 0;
        if (r instanceof AbstractCookingRecipe c) { xp = c.getExperience(); time = c.getCookingTime(); }
        return new Shown(kind, cols, rows, cells, result, xp, time);
    }

    /** tableau des stacks acceptables, résolu UNE fois (jamais par frame). */
    private static ItemStack[] stacksOf(Ingredient ing) {
        if (ing == null || ing.isEmpty()) return EMPTY_STACKS;
        ItemStack[] s = ing.getMatchingStacks();
        return s == null ? EMPTY_STACKS : s;
    }

    static final ItemStack[] EMPTY_STACKS = new ItemStack[0];

    /**
     * Forge : les ingrédients ne sont pas exposés, on les retrouve par prédicat.
     * UN SEUL balayage du registre d'items pour TOUTES les recettes de forge —
     * |items| × |recettes| × 3 tests, fait une fois à la construction.
     */
    private void indexSmithing(List<SmithingRecipe> recipes,
                               net.minecraft.registry.RegistryWrapper.WrapperLookup regs,
                               Set<Item> seen) {
        int n = recipes.size();
        List<List<ItemStack>> tpl = new ArrayList<>(n), base = new ArrayList<>(n), add = new ArrayList<>(n);
        for (int i = 0; i < n; i++) { tpl.add(new ArrayList<>()); base.add(new ArrayList<>()); add.add(new ArrayList<>()); }

        for (Item item : Registries.ITEM) {
            if (item == Items.AIR) continue;
            ItemStack s = item.getDefaultStack();
            for (int i = 0; i < n; i++) {
                SmithingRecipe r = recipes.get(i);
                if (r.testTemplate(s)) tpl.get(i).add(s);
                if (r.testBase(s)) base.get(i).add(s);
                if (r.testAddition(s)) add.get(i).add(s);
            }
        }

        for (int i = 0; i < n; i++) {
            SmithingRecipe r = recipes.get(i);
            ItemStack result;
            try {
                result = r.getResult(regs);
            } catch (Throwable t) {
                continue;
            }
            // smithing_trim n'a pas de résultat fixe → écarté (comme JEI).
            if (result == null || result.isEmpty()) continue;
            ItemStack[][] cells = {
                    tpl.get(i).toArray(EMPTY_STACKS),
                    base.get(i).toArray(EMPTY_STACKS),
                    add.get(i).toArray(EMPTY_STACKS),
            };
            index(new Shown(Kind.SMITHING, 3, 1, cells, result, 0, 0), seen);
        }
    }
}
