package gg.echelon.harbor.item;

import com.mojang.serialization.Codec;
import gg.echelon.harbor.Harbor;
import net.minecraft.component.ComponentType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

/**
 * GLINT TEINTÉ — le scintillement d'enchantement, mais dans la couleur qu'on
 * veut. C'est le marqueur visuel de rareté du mod : un objet « prestige »
 * scintille en violet, un objet de métier au dernier palier en or, etc., sans
 * texture dédiée ni modèle supplémentaire.
 *
 * <h2>Brancher un objet — une ligne</h2>
 *
 * <p><b>À l'enregistrement</b> (l'objet scintille toujours, quel que soit le
 * stack) :</p>
 * <pre>{@code
 * Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, "mon_item"),
 *         new Item(HarborGlint.tint(new Item.Settings().rarity(Rarity.EPIC),
 *                                   HarborGlint.PRESTIGE)));
 * }</pre>
 *
 * <p><b>Sur un {@link ItemStack} précis</b> (drop, palier, récompense) :</p>
 * <pre>{@code
 * HarborGlint.tint(stack, HarborGlint.PRESTIGE);   // pose le glint violet
 * HarborGlint.clear(stack);                        // le retire proprement
 * }</pre>
 *
 * <p>La couleur est un RVB libre ({@code 0xRRGGBB}) : les constantes
 * ({@link #PRESTIGE}, {@link #GOLD}, {@link #HARBOR_CYAN}…) ne sont là que
 * pour la lisibilité des appels.</p>
 *
 * <h2>Ce que ça pose sur l'objet</h2>
 * <ul>
 *   <li>{@link #GLINT_TINT} — {@code harbor:glint_tint}, un entier RVB. C'est
 *       lui que le rendu client lit ({@code HarborGlintRender}).</li>
 *   <li>{@link DataComponentTypes#ENCHANTMENT_GLINT_OVERRIDE} à {@code true} —
 *       sinon un objet non enchanté ne scintillerait pas du tout et la teinte
 *       n'aurait rien à teinter.</li>
 * </ul>
 *
 * <h2>Coexistence avec le vanilla</h2>
 * <ul>
 *   <li>Le glint teinté <b>remplace</b> la passe de glint vanilla (il ne s'y
 *       ajoute pas) : un objet réellement enchanté <i>et</i> teinté ne
 *       scintille qu'une fois, dans la teinte demandée.</li>
 *   <li>Un objet sans {@link #GLINT_TINT} passe par exactement les mêmes
 *       {@code RenderLayer} qu'avant : rendu vanilla bit pour bit.</li>
 *   <li>{@code ENCHANTMENT_GLINT_OVERRIDE} garde son rôle habituel — le poser
 *       à {@code false} après un {@code tint()} éteint le scintillement,
 *       teinte comprise.</li>
 * </ul>
 *
 * <p><b>Câblage</b> : {@code Harbor.onInitialize → HarborGlint.init()}, tout en
 * haut (le composant doit exister avant l'enregistrement des items qui le
 * portent par défaut).</p>
 */
public final class HarborGlint {

    private HarborGlint() {}

    // ── LES TEINTES NOMMÉES (RVB, 0xRRGGBB) ─────────────────────────────────

    /** violet « prestige » — la rareté haute du mod (jeton de labo, amulettes). */
    public static final int PRESTIGE = 0xA855F7;
    /** or — accomplissement, dernier palier, récompense de fin. */
    public static final int GOLD = 0xFFC53D;
    /** cyan Harbor — la couleur d'accent de l'UI, pour les objets « maison ». */
    public static final int HARBOR_CYAN = 0x3FD8C0;
    /** cramoisi — objets de boss / malédiction. */
    public static final int CRIMSON = 0xFF4D5E;
    /** vert abyssal — butin des profondeurs. */
    public static final int ABYSS = 0x5FE08A;

    // ── LE COMPOSANT ────────────────────────────────────────────────────────

    /**
     * {@code harbor:glint_tint} — couleur RVB du scintillement de l'objet.
     * Présent = glint teinté ; absent = glint vanilla. Non nul, sinon la
     * teinte serait noire (le glint est additif) donc invisible.
     */
    public static final ComponentType<Integer> GLINT_TINT =
            ComponentType.<Integer>builder()
                    .codec(Codec.INT)
                    .packetCodec(PacketCodecs.INTEGER)
                    .build();

    private static boolean registered;

    /** enregistre le composant. Idempotent, appelé au tout début de l'init. */
    public static void init() {
        if (registered) return;
        registered = true;
        Registry.register(Registries.DATA_COMPONENT_TYPE,
                Identifier.of(Harbor.MOD_ID, "glint_tint"), GLINT_TINT);
    }

    // ── API ─────────────────────────────────────────────────────────────────

    /**
     * Pose le glint teinté sur un stack (et force le scintillement).
     *
     * @param rgb couleur {@code 0xRRGGBB} ; {@code 0} = retire la teinte.
     * @return le stack, pour chaîner.
     */
    public static ItemStack tint(ItemStack stack, int rgb) {
        if (stack == null || stack.isEmpty()) return stack;
        if ((rgb & 0xFFFFFF) == 0) return clear(stack);
        stack.set(GLINT_TINT, rgb & 0xFFFFFF);
        stack.set(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return stack;
    }

    /** raccourci lisible : {@code tint(stack, PRESTIGE)}. */
    public static ItemStack prestige(ItemStack stack) { return tint(stack, PRESTIGE); }

    /**
     * Retire la teinte ET le forçage de glint — l'objet retrouve son rendu
     * vanilla (il ne scintille plus que s'il est réellement enchanté).
     */
    public static ItemStack clear(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return stack;
        stack.remove(GLINT_TINT);
        stack.remove(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE);
        return stack;
    }

    /**
     * Variante « à l'enregistrement » : pose la teinte en composant PAR DÉFAUT
     * de l'item, donc sur tous ses stacks sans NBT à traîner.
     *
     * @return les mêmes {@link Item.Settings}, pour chaîner.
     */
    public static Item.Settings tint(Item.Settings settings, int rgb) {
        return settings
                .component(GLINT_TINT, rgb & 0xFFFFFF)
                .component(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
    }

    /** couleur RVB du glint de ce stack, ou {@code 0} s'il n'en porte pas. */
    public static int tintOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        Integer v = stack.get(GLINT_TINT);
        return v == null ? 0 : (v & 0xFFFFFF);
    }
}
