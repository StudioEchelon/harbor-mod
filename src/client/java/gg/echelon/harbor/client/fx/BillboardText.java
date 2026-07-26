package gg.echelon.harbor.client.fx;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import org.joml.Matrix4f;

/**
 * HELPER COMMUN pour le texte des billboards world-space (panneaux flottants
 * au-dessus des entités/blocs). Corrige le bug « le texte n'apparaît pas, caché
 * dans le billboard » observé sur tous les HUD flottants.
 *
 * <p>Deux causes se combinaient sur chaque billboard :</p>
 * <ol>
 *   <li><b>Même profondeur.</b> Le texte était dessiné à {@code z = 0}, EXACTEMENT
 *       au plan du panneau (lui aussi à {@code z = 0}). Le panneau l'occultait
 *       (z-fighting / recouvrement).</li>
 *   <li><b>Passes entrelacées / non flushées.</b> Sans {@code imm.draw()} entre la
 *       passe des formes (DebugQuads) et la passe texte, l'{@code Immediate} vide
 *       tout à la fin dans son propre ordre de layers — le panneau pouvait être
 *       peint PAR-DESSUS le texte.</li>
 * </ol>
 *
 * <p>Le fix (identique à celui de {@link CrateFx}) : poser le texte à un petit
 * offset Z vers la caméra ({@link #Z_LIFT}) pour qu'il soit DEVANT le panneau, et
 * flusher explicitement la passe des formes avant la passe texte. Alpha toujours
 * garanti (0xFF…) pour ne jamais rendre un texte invisible.</p>
 */
public final class BillboardText {

    /**
     * Offset Z appliqué au texte dans le repère billboard local. Négatif = vers la
     * caméra (cf. convention {@link CrateFx} : z négatif = plus proche de la caméra),
     * donc DEVANT le panneau qui vit à z = 0. Exprimé en unités "px" du billboard
     * (avant le {@code scale}), comme dans tous les fx.
     */
    public static final float Z_LIFT = -0.8f;

    // ─── Plans de profondeur d'UN billboard, en unités "px" locales (avant scale).
    // Convention du projet : z NÉGATIF = vers la caméra (devant). On empile du plus
    // loin au plus près pour éviter le z-fighting / l'accumulation additive :
    //   ombre (arrière) → panneau → liseré → TEXTE (nettement devant).
    /** ombre portée, la plus en arrière. */
    public static final float Z_SHADOW = 0.5f;
    /** liseré : LÉGÈREMENT en arrière du fond, il ne dépasse donc qu'en périphérie. */
    public static final float Z_BORDER = 0.2f;
    /** fond opaque du panneau. */
    public static final float Z_PANEL = 0f;

    private BillboardText() {}

    /**
     * Flush explicite du provider immédiat : clôt la passe de formes courante avant
     * d'ouvrir la passe texte (jamais deux VertexConsumers entrelacés). No-op si le
     * provider n'est pas un {@link VertexConsumerProvider.Immediate}.
     */
    public static void flush(VertexConsumerProvider consumers) {
        if (consumers instanceof VertexConsumerProvider.Immediate imm) imm.draw();
    }

    /** Compose un ARGB à partir d'un fade [0..1] et d'un RGB blanc (alpha garanti). */
    public static int whiteAlpha(float fade) {
        int a = (int) (net.minecraft.util.math.MathHelper.clamp(fade, 0f, 1f) * 255f);
        return 0xFFFFFF | (a << 24);
    }

    /**
     * Dessine un {@link Text} DEVANT le panneau : offset Z vers la caméra + layer
     * de texte donné, dans sa propre matrice (push/pop, zéro alloc notable).
     *
     * @param argb  couleur ARGB — l'alpha (octet de poids fort) DOIT être non nul.
     * @param bg    couleur de fond du texte (0 = aucun).
     */
    public static void draw(TextRenderer tr, Text text, float x, float y, int argb,
                            MatrixStack ms, VertexConsumerProvider consumers,
                            TextRenderer.TextLayerType layer, int bg) {
        ms.push();
        ms.translate(0, 0, Z_LIFT);
        Matrix4f m = ms.peek().getPositionMatrix();
        tr.draw(text, x, y, argb, false, m, consumers, layer, bg, 0xF000F0);
        ms.pop();
    }

    /** Variante SEE_THROUGH sans fond — le cas le plus courant des billboards. */
    public static void draw(TextRenderer tr, Text text, float x, float y, int argb,
                            MatrixStack ms, VertexConsumerProvider consumers) {
        draw(tr, text, x, y, argb, ms, consumers, TextRenderer.TextLayerType.SEE_THROUGH, 0);
    }

    /** Variante {@link OrderedText} (texte multi-lignes déjà wrappé). */
    public static void draw(TextRenderer tr, OrderedText text, float x, float y, int argb,
                            MatrixStack ms, VertexConsumerProvider consumers,
                            TextRenderer.TextLayerType layer, int bg) {
        ms.push();
        ms.translate(0, 0, Z_LIFT);
        Matrix4f m = ms.peek().getPositionMatrix();
        tr.draw(text, x, y, argb, false, m, consumers, layer, bg, 0xF000F0);
        ms.pop();
    }

    // ═══════════════════════ PANNEAU BILLBOARD ═══════════════════════
    // LA case propre, factorisée, réutilisée par tous les fx world-space.
    // Cause du "brouillard" corrigée ici : avant, chaque fx empilait plusieurs
    // quads translucides AU MÊME z sur RenderLayer.getDebugQuads() (qui n'écrit
    // pas le depth et blende en translucide), et son rrect était fait de 3 quads
    // QUI SE CHEVAUCHENT → double-blend + accumulation = halo flou illisible.
    // Ici : UN fond opaque + au plus un fin liseré, en quads DISJOINTS (aucun
    // recouvrement, donc alpha uniforme même partiel), aux bonnes profondeurs.

    private static float r(int argb) { return ((argb >> 16) & 0xFF) / 255f; }
    private static float g(int argb) { return ((argb >> 8) & 0xFF) / 255f; }
    private static float b(int argb) { return (argb & 0xFF) / 255f; }
    private static float a(int argb) { return ((argb >>> 24) & 0xFF) / 255f; }

    /**
     * Dessine LA case : fond opaque arrondi (au plan {@link #Z_PANEL}) + fin liseré
     * légèrement en arrière ({@link #Z_BORDER}) qui ne dépasse qu'en périphérie.
     * Une seule passe {@code getDebugQuads}, à flusher AVANT de dessiner le texte.
     *
     * @param corner   rayon approché des coins (unités "px" locales)
     * @param bgArgb   fond ARGB (l'alpha est multiplié par {@code fade})
     * @param borderArgb liseré ARGB (alpha nul = pas de liseré)
     * @param fade     fondu distance [0..1]
     */
    public static void panel(Matrix4f m, VertexConsumerProvider consumers,
                             float x0, float y0, float x1, float y1, float corner,
                             int bgArgb, int borderArgb, float fade) {
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getDebugQuads());
        if ((borderArgb >>> 24) != 0) {
            float bw = 1.2f;   // épaisseur du liseré
            rrect(vc, m, x0 - bw, y0 - bw, x1 + bw, y1 + bw, corner + bw,
                    r(borderArgb), g(borderArgb), b(borderArgb), a(borderArgb) * fade, Z_BORDER);
        }
        rrect(vc, m, x0, y0, x1, y1, corner,
                r(bgArgb), g(bgArgb), b(bgArgb), a(bgArgb) * fade, Z_PANEL);
    }

    /**
     * Rectangle à coins adoucis en 3 quads DISJOINTS (jamais de chevauchement →
     * pas de double-blend). Sur le buffer et au plan {@code z} donnés.
     */
    public static void rrect(VertexConsumer vc, Matrix4f m,
                             float x0, float y0, float x1, float y1, float c,
                             float r, float g, float b, float a, float z) {
        if (a <= 0.004f) return;
        c = Math.min(c, Math.min(x1 - x0, y1 - y0) * 0.5f);
        quad(vc, m, x0, y0 + c, x1, y1 - c, r, g, b, a, z);        // bande centrale (pleine largeur)
        quad(vc, m, x0 + c, y0, x1 - c, y0 + c, r, g, b, a, z);    // bande haute (entre les coins)
        quad(vc, m, x0 + c, y1 - c, x1 - c, y1, r, g, b, a, z);    // bande basse (entre les coins)
    }

    /** Quad plan au plan {@code z} (repère billboard local). */
    public static void quad(VertexConsumer vc, Matrix4f m,
                            float x0, float y0, float x1, float y1,
                            float r, float g, float b, float a, float z) {
        if (a <= 0.004f) return;
        vc.vertex(m, x0, y0, z).color(r, g, b, a);
        vc.vertex(m, x0, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y1, z).color(r, g, b, a);
        vc.vertex(m, x1, y0, z).color(r, g, b, a);
    }
}
