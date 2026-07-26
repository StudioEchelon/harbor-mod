package gg.echelon.harbor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.gl.ShaderProgram;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;

/**
 * Mini-moteur vectoriel façon ModernUI : formes SDF antialiasées AU PIXEL
 * D'ÉCRAN par le fragment shader — arrondis parfaits à toute échelle, ombres
 * douces GPU (box-shadow), bordures. Zéro texture, 100 % vecteur.
 */
public final class HarborShaders {

    public static ShaderProgram RRECT;

    private HarborShaders() {}

    public static void init() {
        CoreShaderRegistrationCallback.EVENT.register(ctx -> {
            ctx.register(Identifier.of("harbor", "harbor_rrect"),
                    VertexFormats.POSITION_TEXTURE_COLOR, p -> RRECT = p);
            ctx.register(Identifier.of("harbor", "harbor_ocean"),
                    VertexFormats.POSITION_COLOR,
                    p -> gg.echelon.harbor.client.fx.OceanRenderer.PROGRAM = p);
        });
    }

    /** rectangle arrondi vectoriel : soft=0 bord net AA, soft>0 ombre douce,
     *  border>0 anneau. Coordonnées float — le sous-pixel est réel. */
    public static void rrect(DrawContext ctx, float x, float y, float w, float h,
                             float radius, int argb, float soft, float border) {
        rrect(ctx, x, y, w, h, radius, argb, soft, border, 0f);
    }

    public static void rrect(DrawContext ctx, float x, float y, float w, float h,
                             float radius, int argb, float soft, float border, float grain) {
        rrect(ctx, x, y, w, h, radius, argb, soft, border, grain, 0f, 1f);
    }

    /** variante complète : {@code toonB} > 0 active le MATERIAL TOON (contour
     *  dérivé, biseau éclairé, grain, lèvre) et {@code toonUp} choisit saillant
     *  (+1) ou creusé (-1). Voir {@link #toon}. */
    private static void rrect(DrawContext ctx, float x, float y, float w, float h,
                              float radius, int argb, float soft, float border, float grain,
                              float toonB, float toonUp) {
        rrect(ctx, x, y, w, h, radius, argb, soft, border, grain, toonB, toonUp, 0f, 0f, 0f, 0f);
    }

    /** variante complète v2 : ajoute le MATERIAL STAMP — {@code chamfer} > 0
     *  remplace les coins ronds par des coins chanfreinés (voir {@link #stamp}),
     *  {@code hachure} > 0 grave des lignes horizontales tous les N unités,
     *  {@code punchPeriod}/{@code punchR} > 0 perce de vrais trous (poinçon)
     *  périodiques le long des 4 bords. */
    private static void rrect(DrawContext ctx, float x, float y, float w, float h,
                              float radius, int argb, float soft, float border, float grain,
                              float toonB, float toonUp, float chamfer, float hachure,
                              float punchPeriod, float punchR) {
        rrect(ctx, x, y, w, h, radius, argb, soft, border, grain, toonB, toonUp,
                chamfer, hachure, punchPeriod, punchR, 0f, 0f, 0f, 0f);
    }

    /** variante complète v3 : {@code noise} > 0 transforme le quad en voile de
     *  grain riso plein écran, {@code halftone} > 0 applique la trame. */
    private static void rrect(DrawContext ctx, float x, float y, float w, float h,
                              float radius, int argb, float soft, float border, float grain,
                              float toonB, float toonUp, float chamfer, float hachure,
                              float punchPeriod, float punchR, float noise, float halftone) {
        rrect(ctx, x, y, w, h, radius, argb, soft, border, grain, toonB, toonUp,
                chamfer, hachure, punchPeriod, punchR, noise, halftone, 0f, 0f);
    }

    /** variante complète v4 : {@code screenPitch} > 0 = TRAME EN VOILE (l'encre
     *  ne subsiste que dans les points), pour tramer par-dessus une image. */
    private static void rrect(DrawContext ctx, float x, float y, float w, float h,
                              float radius, int argb, float soft, float border, float grain,
                              float toonB, float toonUp, float chamfer, float hachure,
                              float punchPeriod, float punchR, float noise, float halftone,
                              float screenPitch, float screenDot) {
        if (RRECT == null || w <= 0 || h <= 0) return;
        ctx.draw();   // flush du batch vanilla avant notre draw direct

        float pad = soft > 0 ? soft * 2f + 2f : 1f;   // marge pour l'AA/le flou
        float x0 = x - pad, y0 = y - pad, x1 = x + w + pad, y1 = y + h + pad;
        float uw = w + pad * 2, uh = h + pad * 2;

        RRECT.getUniform("USize").set(uw, uh);
        RRECT.getUniform("URadius").set(radius + (soft > 0 ? soft : 0));
        RRECT.getUniform("USoft").set(soft);
        RRECT.getUniform("UBorder").set(border);
        RRECT.getUniform("UGrain").set(grain);
        // TOUJOURS écrits : un uniform garde sa valeur du draw précédent, donc
        // sans ce reset tout l'écran hériterait du material du dernier appel.
        RRECT.getUniform("UToon").set(toonB, toonUp);
        RRECT.getUniform("UChamfer").set(chamfer);
        RRECT.getUniform("UHachure").set(hachure);
        RRECT.getUniform("UPunch").set(punchPeriod, punchR);
        RRECT.getUniform("UNoise").set(noise);
        RRECT.getUniform("UHalftone").set(halftone);
        RRECT.getUniform("UScreen").set(screenPitch, screenDot);

        float a = ((argb >>> 24) & 0xFF) / 255f;
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;

        Matrix4f m = ctx.getMatrices().peek().getPositionMatrix();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(() -> RRECT);
        var bb = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS,
                VertexFormats.POSITION_TEXTURE_COLOR);
        bb.vertex(m, x0, y0, 0).texture(0, 0).color(r, g, b, a);
        bb.vertex(m, x0, y1, 0).texture(0, 1).color(r, g, b, a);
        bb.vertex(m, x1, y1, 0).texture(1, 1).color(r, g, b, a);
        bb.vertex(m, x1, y0, 0).texture(1, 0).color(r, g, b, a);
        BufferRenderer.drawWithGlobalProgram(bb.end());
        RenderSystem.disableBlend();
    }

    public static void rrect(DrawContext ctx, float x, float y, float w, float h,
                             float radius, int argb) {
        rrect(ctx, x, y, w, h, radius, argb, 0, 0);
    }

    // ── MATERIAL TOON ───────────────────────────────────────────────────────
    // Le style du logo Harbor sur n'importe quelle boîte, en UN SEUL quad : le
    // contour teinté, le dégradé, le biseau éclairé, l'occlusion de contact, la
    // lèvre, le grain et le vernis sont tous calculés par le fragment shader à
    // partir de la seule couleur passée. Aucune texture, net à toute échelle.

    /** épaisseur nominale du contour, en unités GUI. */
    public static final float TOON_BORDER = 2.5f;

    /** MATERIAL TOON. {@code up} = true pour une surface saillante (touche,
     *  carte, ligne sélectionnée), false pour un logement creusé (ligne au
     *  repos, slot, champ, jauge).
     *
     *  <p>Sous ~14 unités de haut le contour mangerait toute la face : on
     *  retombe alors sur un {@link #rrect} nu, volontairement. */
    public static void toon(DrawContext ctx, float x, float y, float w, float h,
                            float radius, int argb, boolean up) {
        if (w < 10f || h < 14f) { rrect(ctx, x, y, w, h, radius, argb); return; }
        // le contour ne dépasse jamais 14 % du petit côté (petits badges)
        float b = Math.min(TOON_BORDER, Math.min(w, h) * 0.14f);
        rrect(ctx, x, y, w, h, radius, argb, 0f, 0f, 0f, b, up ? 1f : -1f);
    }

    /** raccourci : surface saillante. */
    public static void toon(DrawContext ctx, float x, float y, float w, float h,
                            float radius, int argb) {
        toon(ctx, x, y, w, h, radius, argb, true);
    }

    // ── MATERIAL STAMP (DA « timbre ») ───────────────────────────────────────
    // Panneau de fond : coins chanfreinés, hachure gravée, poinçon (vrais trous
    // périodiques le long des 4 bords), grain — le tout en UN SEUL quad, comme
    // TOON. Réservé aux panneaux/listes ; le chrome cliquable (boutons, badges)
    // reste sur {@link #toon} — deux materials, jamais mélangés sur un même
    // élément dans cette DA.

    /** chanfrein nominal (unités GUI). */
    public static final float STAMP_CHAMFER = 12f;
    /** pas de la hachure gravée (unités GUI). */
    public static final float STAMP_HACHURE = 4.5f;
    /** période et rayon du poinçon (unités GUI). */
    public static final float STAMP_PUNCH_PERIOD = 17f, STAMP_PUNCH_R = 4f;

    /** MATERIAL STAMP complet. Sous ~28 unités de petit côté, le poinçon
     *  mangerait toute la bordure : on retombe sur la hachure seule. */
    public static void stamp(DrawContext ctx, float x, float y, float w, float h, int argb) {
        boolean bigEnough = Math.min(w, h) >= 28f;
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0.4f, 0f, 1f,
                STAMP_CHAMFER, STAMP_HACHURE,
                bigEnough ? STAMP_PUNCH_PERIOD : 0f, bigEnough ? STAMP_PUNCH_R : 0f);
    }

    /** TOUCHE : material TOON posé sur une silhouette à coins CHANFREINÉS —
     *  donc la même géométrie que {@link #stamp}. Boutons et panneaux parlent
     *  ainsi la même langue, au lieu d'opposer pilules arrondies et panneaux
     *  chanfreinés. Contour, biseau, occlusion et grain restent dérivés de la
     *  seule couleur passée : <b>1 quad</b>, contre ~10 pour rrect+embossTop. */
    public static void key(DrawContext ctx, float x, float y, float w, float h,
                           float chamfer, int argb, boolean up) {
        if (w < 10f || h < 12f) { rrect(ctx, x, y, w, h, 2f, argb); return; }
        float b = Math.min(TOON_BORDER, Math.min(w, h) * 0.14f);
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0f, b, up ? 1f : -1f, chamfer, 0f, 0f, 0f);
    }

    // ── FINITIONS RISO ──────────────────────────────────────────────────────

    /** force du grain plein écran. Volontairement faible : au-delà de ~0.10 le
     *  texte fin de Minecraft devient sale plutôt que texturé. */
    public static final float RISO_GRAIN = 0.055f;

    /** GRAIN RISO PLEIN ÉCRAN — <b>1 quad</b>, à dessiner en DERNIER, par-dessus
     *  tout le contenu. C'est la pièce qui manquait pour que l'interface lise
     *  comme UNE feuille imprimée : le grain doit être continu d'un panneau à
     *  l'autre, pas propre à chaque élément. */
    public static void risoGrain(DrawContext ctx, int screenW, int screenH) {
        rrect(ctx, 0, 0, screenW, screenH, 0f, 0xFFFFFFFF, 0f, 0f, 0f, 0f, 1f,
                0f, 0f, 0f, 0f, RISO_GRAIN, 0f);
    }

    /** TRAME EN VOILE, à poser PAR-DESSUS une image (le key-art du menu) :
     *  l'encre ne subsiste que dans les points de la trame, tournée à 15°.
     *
     *  <p>C'est la seule façon de tramer une texture ici — {@link #halftone}
     *  module la couleur du quad, donc il ne peut rien faire au-dessus d'une
     *  image ; ce mode-ci porte la trame dans l'ALPHA.
     *
     *  @param pitch pas de la trame en pixels (4–6 = fin, 8+ = gros points)
     *  @param dot   taille du point, 0→0.5 (0.28 ≈ trame légère) */
    public static void screen(DrawContext ctx, float x, float y, float w, float h,
                              int argb, float pitch, float dot) {
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, pitch, dot);
    }

    /** DEMI-TON sérigraphique sur une zone (trame à 15°, pas en pixels).
     *  Réservé aux VISUELS (portraits, vignettes, cartes) — jamais sur du
     *  chrome, sinon l'interface devient illisible. */
    public static void halftone(DrawContext ctx, float x, float y, float w, float h,
                                float chamfer, int argb, float pitch) {
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0f, 0f, 1f, chamfer, 0f, 0f, 0f, 0f, pitch);
    }

    /** VIGNETTE : assombrit les bords d'un panneau pour lui donner du poids
     *  (le kit la posait sur chaque carte). Deux voiles concentriques suffisent
     *  — un vrai dégradé radial coûterait une passe de plus pour rien. */
    public static void vignette(DrawContext ctx, float x, float y, float w, float h, float chamfer) {
        rrect(ctx, x, y, w, h, 0f, 0x14000000, 0f, 0f, 0f, 0f, 1f, chamfer, 0f, 0f, 0f);
        float i = Math.min(w, h) * 0.14f;
        rrect(ctx, x + i, y + i, w - i * 2, h - i * 2, 0f, 0x0EFFFFFF, 0f, 0f, 0f, 0f, 1f,
                Math.max(0f, chamfer - i), 0f, 0f, 0f);
    }

    /** MATERIAL STAMP à réglages explicites — pour les surfaces qui ont besoin
     *  d'une autre échelle que le panneau plein écran (infobulle, carte, chip).
     *  Passer 0 en {@code punchPeriod} désactive le poinçon.
     *
     *  <p><b>Ne JAMAIS dessiner d'ombre portée derrière une surface poinçonnée :</b>
     *  le poinçon perce réellement l'alpha, donc chaque trou révélerait l'ombre
     *  — on obtient des demi-disques noirs au lieu du décor. */
    public static void stamp(DrawContext ctx, float x, float y, float w, float h, int argb,
                             float chamfer, float hachure, float punchPeriod, float punchR) {
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0.4f, 0f, 1f,
                chamfer, hachure, punchPeriod, punchR);
    }

    /** variante sans poinçon (listes internes, champs — le poinçon est réservé
     *  au panneau extérieur, sinon deux grilles de trous se chevauchent). */
    public static void stampPlain(DrawContext ctx, float x, float y, float w, float h, int argb) {
        rrect(ctx, x, y, w, h, 0f, argb, 0f, 0f, 0.35f, 0f, 1f, STAMP_CHAMFER * 0.6f, STAMP_HACHURE, 0f, 0f);
    }

    /** encre du material, exposée pour les textes et les séparateurs qui doivent
     *  s'accorder au contour d'une surface donnée. Même formule que le shader. */
    public static int toonInk(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        int m = (r + g + b) / 3;
        r = (int) ((r * 0.58f + m * 0.42f) * 0.20f);
        g = (int) ((g * 0.58f + m * 0.42f) * 0.22f);
        b = (int) ((b * 0.58f + m * 0.42f) * 0.21f);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** LETTRAGE façon logo : contour 8 directions + extrusion sous la face.
     *  Réservé aux titres — 10 passes de texte, hors de question sur du corps. */
    public static void toonText(net.minecraft.client.gui.DrawContext ctx,
                                net.minecraft.client.font.TextRenderer tr,
                                net.minecraft.text.Text t, int x, int y, int face, int lip) {
        int o = toonInk(face);
        ctx.drawText(tr, t, x, y + 4, o, false);       // ombre de l'extrusion
        ctx.drawText(tr, t, x, y + 3, lip, false);     // flanc de l'extrusion
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx != 0 || dy != 0) ctx.drawText(tr, t, x + dx, y + dy, o, false);
            }
        }
        ctx.drawText(tr, t, x, y, face, false);
    }

    /** ombre douce type CSS box-shadow. */
    public static void shadow(DrawContext ctx, float x, float y, float w, float h,
                              float radius, float blur, int argb) {
        rrect(ctx, x, y, w, h, radius, argb, blur, 0);
    }

    /** bordure (anneau) vectorielle. */
    public static void outline(DrawContext ctx, float x, float y, float w, float h,
                               float radius, float thickness, int argb) {
        rrect(ctx, x, y, w, h, radius, argb, 0, thickness);
    }

    // ── RELIEF / PROFONDEUR ─────────────────────────────────────────────────
    // Fines couches translucides posées PAR-DESSUS une forme déjà dessinée
    // (donc dans la même passe : quads rrect en séquence, jamais deux consumers
    // entrelacés). Translucides → s'adaptent à n'importe quelle couleur de base.
    // Lumière venant du HAUT : clair en haut, sombre en bas. Zéro allocation.

    /** liseré clair (highlight haut d'une surface bombée). */
    public static final int HILITE = 0x2BFFFFFF;
    /** liseré clair atténué (highlight de reprise, ex. bas d'un creux). */
    public static final int HILITE_SOFT = 0x1CFFFFFF;
    /** ombre interne (bord bas d'une surface bombée / haut d'un creux). */
    public static final int INNER_SHADOW = 0x2E000000;

    private static float bevelInset(float radius) {
        // les liserés sont des bandes DROITES : il faut rentrer d'au moins le
        // rayon du coin, sinon la bande dépasse de la courbe (lignes qui
        // débordent des cartes arrondies).
        return Math.max(2.5f, radius * 0.80f) + 1f;
    }

    /** Surface BOMBÉE : fine bande claire en haut + ombre interne en bas → la
     *  surface paraît en relief (lumière du haut). À appeler JUSTE APRÈS la forme
     *  de base (même séquence de quads). Léger : 2 quads SDF. */
    public static void embossTop(DrawContext ctx, float x, float y, float w, float h, float radius) {
        embossTop(ctx, x, y, w, h, radius, HILITE, INNER_SHADOW);
    }

    public static void embossTop(DrawContext ctx, float x, float y, float w, float h,
                                 float radius, int hiArgb, int loArgb) {
        if (w <= 4 || h <= 4) return;
        float ins = bevelInset(radius);
        float bw = w - ins * 2;
        if (bw <= 0) return;
        // toutes les couches restent DANS la forme : boîte (x+1, y+1, w-2, h-2)
        float ix = x + 1f, iy = y + 1f, iw = w - 2f, ih = h - 2f;
        float ir = Math.max(0f, Math.min(radius - 1f, ih / 2f));
        // MODELÉ NON-LINÉAIRE : 3 calottes lumineuses EMBOÎTÉES de plus en plus
        // fines et denses vers le haut → le cumul des alphas dessine un dégradé
        // quadratique (lumière physique qui glisse sur une surface bombée),
        // pas une bande uniforme.
        capDown(ctx, ix, iy, iw, ih * 0.45f, ir, 0x08FFFFFF);
        capDown(ctx, ix, iy, iw, ih * 0.26f, ir, 0x0EFFFFFF);
        capDown(ctx, ix, iy, iw, ih * 0.12f, ir, 0x16FFFFFF);
        // 2 ombres internes emboîtées en bas : le bord bas décroche de la lumière
        capUp(ctx, ix, iy, iw, ih, ih * 0.18f, ir, 0x10000000);
        capUp(ctx, ix, iy, iw, ih, ih * 0.08f, ir, 0x1A000000);
        // liserés fins (inset du rayon pour ne jamais déborder des coins)
        rrect(ctx, x + ins, y + 1f, bw, 1.5f, 0.75f, hiArgb);           // highlight haut
        rrect(ctx, x + ins, y + h - 2.7f, bw, 1.5f, 0.75f, loArgb);     // ombre interne bas
        // GRAIN feutré par pixel sur toute la surface (matière, pas plastique)
        rrect(ctx, ix, iy, iw, ih, ir, 0x12FFFFFF, 0f, 0f, 0.55f);
    }

    /** calotte accrochée au bord HAUT de la boîte intérieure (rayon clampé). */
    private static void capDown(DrawContext ctx, float ix, float iy, float iw,
                                float capH, float ir, int argb) {
        if (capH < 2f) return;
        rrect(ctx, ix, iy, iw, capH, Math.min(ir, capH / 2f), argb);
    }

    /** calotte accrochée au bord BAS de la boîte intérieure (rayon clampé). */
    private static void capUp(DrawContext ctx, float ix, float iy, float iw, float ih,
                              float capH, float ir, int argb) {
        if (capH < 2f) return;
        rrect(ctx, ix, iy + ih - capH, iw, capH, Math.min(ir, capH / 2f), argb);
    }

    /** Surface CREUSÉE (slot / case) : ombre interne en haut + reprise claire en
     *  bas → inverse d'une surface bombée, la case paraît enfoncée. 2 quads. */
    public static void embossInset(DrawContext ctx, float x, float y, float w, float h, float radius) {
        if (w <= 4 || h <= 4) return;
        float ins = bevelInset(radius);
        float bw = w - ins * 2;
        if (bw <= 0) return;
        // boîte intérieure : les couches ne dépassent jamais la forme
        float ix = x + 1f, iy = y + 1f, iw = w - 2f, ih = h - 2f;
        float ir = Math.max(0f, Math.min(radius - 1f, ih / 2f));
        // CREUX NON-LINÉAIRE : 3 voiles d'ombre EMBOÎTÉS en haut, plus profonds
        // près du bord → dégradé quadratique, la case est vraiment ENFONCÉE
        capDown(ctx, ix, iy, iw, ih * 0.45f, ir, 0x0A000000);
        capDown(ctx, ix, iy, iw, ih * 0.26f, ir, 0x12000000);
        capDown(ctx, ix, iy, iw, ih * 0.12f, ir, 0x1A000000);
        // 2 reprises de lumière douces en bas (le fond du creux ré-accroche)
        capUp(ctx, ix, iy, iw, ih, ih * 0.18f, ir, 0x0AFFFFFF);
        capUp(ctx, ix, iy, iw, ih, ih * 0.08f, ir, 0x12FFFFFF);
        // liserés fins
        rrect(ctx, x + ins, y + 1f, bw, 1.5f, 0.75f, INNER_SHADOW);     // ombre interne haut
        rrect(ctx, x + ins, y + h - 2.7f, bw, 1.5f, 0.75f, HILITE_SOFT);// reprise claire bas
        // grain léger dans le creux aussi (matière homogène)
        rrect(ctx, ix, iy, iw, ih, ir, 0x0E000000, 0f, 0f, 0.45f);
    }
}
