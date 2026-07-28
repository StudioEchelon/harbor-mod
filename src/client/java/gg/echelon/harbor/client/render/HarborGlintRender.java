package gg.echelon.harbor.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.item.HarborGlint;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * RENDU DU GLINT TEINTÉ — côté client de {@link HarborGlint}.
 *
 * <h2>Comment le vanilla scintille</h2>
 * <p>Le glint n'est pas une texture d'objet : c'est la géométrie du modèle
 * <b>redessinée une seconde fois</b> ({@code VertexConsumers.union}) dans un
 * {@code RenderLayer} dédié ({@code RenderLayer.getGlint()},
 * {@code getEntityGlint()}, {@code getArmorEntityGlint()}…) qui échantillonne
 * {@code textures/misc/enchanted_glint_item.png} à travers une matrice de
 * texture animée, en additif et en <b>test de profondeur EQUAL</b> — c'est ce
 * test qui fait coller le scintillement à la silhouette exacte de l'objet.</p>
 *
 * <h2>L'approche retenue : un RenderLayer clone par teinte</h2>
 * <p>Le format de sommet du glint est {@code POSITION_TEXTURE} : <b>aucun</b>
 * canal de couleur par sommet, donc impossible de teinter en écrivant les
 * vertices. En revanche le shader {@code rendertype_glint} expose l'uniform
 * {@code ColorModulator}, alimenté par {@code RenderSystem.setShaderColor}.</p>
 *
 * <p>On construit donc, par couleur, un {@link Tinted} : un {@code RenderLayer}
 * qui <b>délègue intégralement</b> ses phases au layer de glint vanilla
 * (mêmes shader, texture, blending, depth test, matrice animée) et se contente
 * d'encadrer le draw d'un {@code setShaderColor(r,g,b,1)} / retour au blanc.
 * Zéro shader custom, zéro texture supplémentaire, zéro copie de code vanilla —
 * et le shader UI {@code harbor_rrect.fsh} n'est pas concerné (c'est de l'UI,
 * pas du rendu d'objet).</p>
 *
 * <p>L'aiguillage se fait par mixin : {@code GlintItemRendererMixin} /
 * {@code GlintArmorFeatureMixin} publient la teinte de l'objet en cours de
 * rendu, et {@code GlintLayerMixin} substitue le clone teinté au layer vanilla
 * au moment où celui-ci est demandé. Sans composant → aucune substitution →
 * rendu vanilla intact ; avec composant → le clone <i>remplace</i> la passe
 * vanilla, donc jamais deux scintillements superposés.</p>
 *
 * <p>Dernier détail, mais vital : le glint est en depth-test EQUAL, il doit
 * donc être dessiné <b>après</b> la géométrie de l'objet. Un layer inconnu du
 * {@code VertexConsumerProvider.Immediate} tomberait dans le tampon de repli,
 * vidé en PREMIER — le scintillement serait invisible. D'où
 * {@code GlintBufferAllocMixin}, qui donne à chaque layer teinté son propre
 * {@code BufferAllocator} en fin de séquence.</p>
 */
public final class HarborGlintRender {

    private HarborGlintRender() {}

    // ── LE LAYER TEINTÉ ─────────────────────────────────────────────────────

    /**
     * Clone d'un layer de glint vanilla dont le seul ajout est la modulation de
     * couleur. Le marqueur de type sert aussi au mixin d'allocation de tampon.
     */
    public static final class Tinted extends RenderLayer {
        private Tinted(String name, RenderLayer base, float r, float g, float b) {
            super(name,
                    base.getVertexFormat(),
                    base.getDrawMode(),
                    base.getExpectedBufferSize(),
                    base.hasCrumbling(),
                    base.isTranslucent(),
                    () -> { base.startDrawing(); RenderSystem.setShaderColor(r, g, b, 1.0f); },
                    () -> { RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f); base.endDrawing(); });
        }
    }

    /** cache des clones : un par (layer de glint vanilla, couleur). */
    private static final Map<RenderLayer, Map<Integer, RenderLayer>> CACHE = new HashMap<>();

    /**
     * Le clone teinté de {@code base} pour cette couleur, créé à la demande.
     * Appelé sur le thread de rendu uniquement.
     *
     * @param rgb couleur {@code 0xRRGGBB} ; {@code 0} renvoie {@code base}.
     */
    public static RenderLayer tinted(RenderLayer base, int rgb) {
        int c = rgb & 0xFFFFFF;
        if (c == 0 || base == null) return base;
        return CACHE.computeIfAbsent(base, b -> new HashMap<>())
                .computeIfAbsent(c, k -> new Tinted(
                        base + "_harbor_tint_" + Integer.toHexString(k), base,
                        ((k >> 16) & 0xFF) / 255.0f,
                        ((k >> 8) & 0xFF) / 255.0f,
                        (k & 0xFF) / 255.0f));
    }

    // ── LA TEINTE « EN COURS DE RENDU » ─────────────────────────────────────
    //
    // Pile parce que le rendu d'objet s'imbrique (modèles builtin, bundles) :
    // un objet non teinté rendu à l'intérieur d'un objet teinté doit retomber
    // sur le glint vanilla, pas hériter de la teinte du parent.

    private static final int[] STACK = new int[16];
    private static int depth;

    /** entre dans le rendu d'un objet : mémorise sa teinte (0 = aucune). */
    public static void push(ItemStack stack) {
        int t = HarborGlint.tintOf(stack);
        if (depth < STACK.length) STACK[depth] = t;
        depth++;
    }

    /** sort du rendu de l'objet courant. */
    public static void pop() {
        if (depth > 0) depth--;
    }

    /** teinte de l'objet en cours de rendu, {@code 0} si aucune. */
    public static int currentTint() {
        return (depth > 0 && depth <= STACK.length) ? STACK[depth - 1] : 0;
    }
}
