package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborFoods;
import gg.echelon.harbor.HarborRanch;
import net.minecraft.entity.Entity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * CATALOGUE DES ESPÈCES DE VIVIER (Phase 1 « Le ranch qui paie », étendu
 * Phase 2 « L'expédition dirigée »).
 *
 * <p>Une espèce = un simple re-tag d'entités EXISTANTES (poissons custom Harbor
 * + poissons vanilla). AUCUN nouveau worldgen ni nouvelle entité : on capture ce
 * qui nage déjà. Chaque espèce déclare :
 * <ul>
 *   <li>sa <b>nourriture préférée</b> (dans le vivier → production ×2) ;</li>
 *   <li>son <b>plort</b> (l'objet produit passivement) ;</li>
 *   <li>l'<b>item de rendu</b> (montré en train de nager dans le BER, ZÉRO entité) ;</li>
 *   <li>son <b>ZONAGE</b> (Phase 2) : région {@link SeaRegions} d'origine et
 *       profondeur minimale de capture. Le même poisson vanilla capturé à la
 *       surface du LAGON ou plongé dans LES ABYSSES ne donne PAS la même espèce
 *       — c'est le zonage qui crée les variantes rares.</li>
 * </ul>
 *
 * <p>Les items (plort/food/render) sont résolus par {@link Supplier} : ils sont
 * enregistrés APRÈS l'init de cette enum (HarborRanch/HarborFoods), donc on ne
 * les fige jamais à la construction de l'enum.
 */
public enum Species {

    // ── espèces COMMUNES (palier 1, plorts CoinZ) : capturables partout, en surface ──
    // id NBT              clé i18n                       plort                              nourriture préférée              rendu (item "poisson")        kind        région   prof.min  rare
    LANTERNFISH("lanternfish", "harbor.species.lanternfish",
            () -> HarborRanch.PLORT_LANTERN_EGG, () -> HarborFoods.DRIED_SEAWEED, () -> HarborFoods.RAW_LANTERNFISH,
            EntityKind.LANTERN, SeaRegions.ANYWHERE, 0, false),

    ABYSS_ANGLER("abyss_angler", "harbor.species.abyss_angler",
            () -> HarborRanch.PLORT_GLIMMER_SCALE, () -> HarborFoods.RAW_LANTERNFISH, () -> HarborFoods.RAW_ANGLERFISH,
            EntityKind.ANGLER, SeaRegions.ANYWHERE, 0, false),

    COD("cod", "harbor.species.cod",
            () -> HarborRanch.PLORT_JELLY_PEARL, () -> Items.KELP, () -> Items.COD,
            EntityKind.COD, SeaRegions.ANYWHERE, 0, false),

    SALMON("salmon", "harbor.species.salmon",
            () -> HarborRanch.PLORT_JELLY_PEARL, () -> Items.KELP, () -> Items.SALMON,
            EntityKind.SALMON, SeaRegions.ANYWHERE, 0, false),

    TROPICAL_FISH("tropical_fish", "harbor.species.tropical_fish",
            () -> HarborRanch.PLORT_GLIMMER_SCALE, () -> Items.KELP, () -> Items.TROPICAL_FISH,
            EntityKind.TROPICAL, SeaRegions.ANYWHERE, 0, false),

    // ── espèces RARES (palier 2 « abyssal », plorts ÉMERAUDES) : zonées + gatées en profondeur ──
    /** hareng des glaces — banc argenté de la MER DES GLACES (surface). */
    FROST_HERRING("frost_herring", "harbor.species.frost_herring",
            () -> HarborRanch.PLORT_ABYSS_PEARL, () -> Items.KELP, () -> Items.COD,
            EntityKind.COD, SeaRegions.GLACES, 0, true),

    /** dard de jade — poisson iridescent de la MER DE JADE (surface). */
    JADE_DARTER("jade_darter", "harbor.species.jade_darter",
            () -> HarborRanch.PLORT_ABYSS_PEARL, () -> Items.KELP, () -> Items.TROPICAL_FISH,
            EntityKind.TROPICAL, SeaRegions.JADE, 0, true),

    /** lanterne-abysse — poisson-lanterne pris en PROFONDEUR dans LES ABYSSES. */
    GLIMMER_LANTERN("glimmer_lantern", "harbor.species.glimmer_lantern",
            () -> HarborRanch.PLORT_ABYSS_PEARL, () -> HarborFoods.RAW_LANTERNFISH, () -> HarborFoods.RAW_LANTERNFISH,
            EntityKind.LANTERN, SeaRegions.ABYSSES, 60, true),

    /** gueule-du-vide — baudroie des abysses prise TRÈS PROFOND : le plort le plus cher. */
    VOIDMAW_ANGLER("voidmaw_angler", "harbor.species.voidmaw_angler",
            () -> HarborRanch.PLORT_VOID_SCALE, () -> HarborFoods.RAW_ANGLERFISH, () -> HarborFoods.RAW_ANGLERFISH,
            EntityKind.ANGLER, SeaRegions.ABYSSES, 110, true);

    /** type d'entité vanilla/Harbor dont une espèce est le re-tag. */
    public enum EntityKind { LANTERN, ANGLER, COD, SALMON, TROPICAL }

    private final String id;
    private final String nameKey;
    private final Supplier<Item> plort;
    private final Supplier<Item> preferredFood;
    private final Supplier<Item> renderItem;
    private final EntityKind kind;
    private final int region;     // SeaRegions.ANYWHERE (-1) ou 0..4
    private final int minDepth;   // profondeur mini de capture (m sous la surface)
    private final boolean rare;

    Species(String id, String nameKey, Supplier<Item> plort, Supplier<Item> preferredFood, Supplier<Item> renderItem,
            EntityKind kind, int region, int minDepth, boolean rare) {
        this.id = id;
        this.nameKey = nameKey;
        this.plort = plort;
        this.preferredFood = preferredFood;
        this.renderItem = renderItem;
        this.kind = kind;
        this.region = region;
        this.minDepth = minDepth;
        this.rare = rare;
    }

    public String id() { return id; }
    public String nameKey() { return nameKey; }
    public Item plort() { return plort.get(); }
    public Item preferredFood() { return preferredFood.get(); }
    public Item renderItem() { return renderItem.get(); }
    public EntityKind kind() { return kind; }
    public int region() { return region; }
    public int minDepth() { return minDepth; }
    public boolean rare() { return rare; }

    /** résout un id NBT en espèce, {@code null} si inconnu (bocal corrompu). */
    public static Species byId(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Species s : values()) if (s.id.equals(id)) return s;
        return null;
    }

    /**
     * WHITELIST STRICTE de capture : uniquement de petits critters aquatiques.
     * Renvoie {@code null} pour TOUT le reste — jamais de boss (Kraken), de
     * requin, de joueur ni de mob hostile.
     */
    public static EntityKind kindOf(Entity e) {
        if (e instanceof gg.echelon.harbor.entity.LanternfishEntity) return EntityKind.LANTERN;
        if (e instanceof gg.echelon.harbor.entity.AbyssAnglerEntity) return EntityKind.ANGLER;
        if (e instanceof net.minecraft.entity.passive.CodEntity) return EntityKind.COD;
        if (e instanceof net.minecraft.entity.passive.SalmonEntity) return EntityKind.SALMON;
        if (e instanceof net.minecraft.entity.passive.TropicalFishEntity) return EntityKind.TROPICAL;
        return null;
    }

    /** compat Phase 1 : l'espèce COMMUNE d'une entité (ignore le zonage). */
    public static Species fromEntity(Entity e) {
        EntityKind k = kindOf(e);
        if (k == null) return null;
        for (Species s : values()) if (!s.rare && s.kind == k) return s;
        return null;
    }

    /**
     * ZONAGE (Phase 2) : quelle espèce donne la capture de cette entité À CET
     * ENDROIT. On teste les variantes RARES d'abord (région + profondeur
     * exigées) puis on retombe sur l'espèce commune. C'est cette fonction qui
     * fait qu'un poisson-lanterne pris à −120 m dans LES ABYSSES devient un
     * {@code GLIMMER_LANTERN} (plort émeraude), et un simple {@code LANTERNFISH}
     * ailleurs.
     *
     * @param region résultat de {@link SeaRegions#regionId}
     * @param depth  profondeur de capture en mètres (surface = 0)
     */
    public static Species fromCapture(Entity e, int region, int depth) {
        EntityKind k = kindOf(e);
        if (k == null) return null;
        Species common = null;
        for (Species s : values()) {
            if (s.kind != k) continue;
            if (!s.rare) { common = s; continue; }
            if (s.allowsHere(region, depth)) return s;   // variante rare prioritaire
        }
        return common;
    }

    /** l'espèce peut-elle être capturée à cette région/profondeur ? */
    public boolean allowsHere(int region, int depth) {
        if (this.region != SeaRegions.ANYWHERE && this.region != region) return false;
        return depth >= this.minDepth;
    }

    /** espèces RARES rattachées à une région (pour la carte de zone / le codex). */
    public static List<Species> rareSet(int region) {
        List<Species> out = new ArrayList<>();
        for (Species s : values()) if (s.rare && s.region == region) out.add(s);
        return out;
    }

    /** un item est-il la nourriture préférée d'AU MOINS une espèce ? (filtre du slot d'entrée du vivier). */
    public static boolean isAnyFeed(Item item) {
        if (item == null) return false;
        for (Species s : values()) if (s.preferredFood() == item) return true;
        return false;
    }
}
