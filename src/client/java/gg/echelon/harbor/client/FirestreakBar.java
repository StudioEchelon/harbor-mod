package gg.echelon.harbor.client;

import gg.echelon.harbor.Harbor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * BARRE DE FIRESTREAK — rendu partagé par le HUD ({@link FirestreakHud}) et
 * l'écran ({@link FirestreakScreen}). Un seul asset, aucune forme ajoutée.
 *
 * <h2>L'asset</h2>
 * {@code assets/harbor/textures/gui/firestreak/bar.png}, <b>1403 × 347</b>.
 * Coordonnées MESURÉES sur le fichier (balayage alpha + couleurs), pas
 * devinées — mais laissées en constantes pour un ajustement à l'œil après le
 * premier test en jeu :
 * <ul>
 *   <li>Marges transparentes : rien avant x=110, rien après x=1321, rien
 *       au-dessus de y=17 ni sous y=280. Le coin haut-droit est vide (la
 *       flamme ne déborde qu'en HAUT À GAUCHE).</li>
 *   <li>Corps de la barre (contour brun compris) : y 98 → 249, il court
 *       jusqu'à x=1321 et s'arrête donc avant le bord droit de l'image.</li>
 *   <li>Contour brun {@code #4A1B1B} : ~21 px d'épaisseur.</li>
 *   <li>Intérieur rouge {@code #FF6142} : y 119 → 230, x jusqu'à 1303.</li>
 *   <li>Flamme (orange/jaune) : x 110 → ~320, y 17 → 280 — elle RECOUVRE le
 *       capuchon gauche de la barre, d'où {@link #FILL_U0} calé à 318.</li>
 * </ul>
 *
 * <h2>Comment le remplissage est fait</h2>
 * <p>Pas de rectangle plein posé par-dessus : ça écraserait le contour arrondi
 * et le dégradé. On dessine l'asset DEUX fois —
 * <ol>
 *   <li>une passe « éteinte », l'image entière assombrie ({@link #DIM_R}…) ;</li>
 *   <li>une passe « allumée » en <b>découpe en U</b> : seule la tranche source
 *       {@code [0 → cutU]} est blittée, à sa largeur destination
 *       proportionnelle.</li>
 * </ol>
 * La frontière balaie l'intérieur rouge de {@link #FILL_U0} à {@link #FILL_U1}.
 * Comme la flamme vit entièrement à gauche de {@link #FILL_U0}, elle est
 * toujours allumée dès qu'il y a une série — voulu : c'est la mèche.</p>
 *
 * <p><b>Repli :</b> si la texture est absente du pack (asset pas encore
 * déposé), {@link #present()} renvoie false et on ne dessine RIEN — jamais le
 * carré blanc « texture manquante ». La vérification est faite une seule fois
 * et remise à zéro à chaque rechargement de ressources.</p>
 */
public final class FirestreakBar {

    private FirestreakBar() {}

    public static final Identifier TEX =
            Identifier.of(Harbor.MOD_ID, "textures/gui/firestreak/bar.png");

    // ── dimensions RÉELLES du fichier ──────────────────────────────────
    public static final int IMG_W = 1403, IMG_H = 347;

    // ── zone utile du remplissage, en pixels SOURCE (ajustables à l'œil) ──
    /** bord gauche de l'intérieur rouge, juste à droite de la flamme. */
    public static final int FILL_U0 = 318;
    /** bord droit de l'intérieur rouge, avant le contour brun de droite. */
    public static final int FILL_U1 = 1303;

    // ── corps de la barre, en pixels SOURCE (pour poser le texte dedans) ──
    /** haut / bas de l'INTÉRIEUR rouge (contour brun exclu). */
    public static final int BAR_V0 = 119, BAR_V1 = 230;

    /** teinte de la passe « éteinte » — braise froide, pas du gris mort. */
    private static final float DIM_R = 0.40f, DIM_G = 0.30f, DIM_B = 0.28f;

    /** ratio hauteur/largeur de l'image : {@code h = w * RATIO}. */
    public static final float RATIO = IMG_H / (float) IMG_W;

    // ── présence de la texture (repli propre) ──────────────────────────

    private static int checkedAtReload = -1;
    private static boolean present;

    /** la texture est-elle réellement dans le pack ? (vérifié une fois) */
    public static boolean present() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return false;
        // les ressources rechargées invalident le cache : on se raccroche à
        // l'identité du gestionnaire, sans écouter d'événement.
        int stamp = System.identityHashCode(mc.getResourceManager());
        if (stamp != checkedAtReload) {
            checkedAtReload = stamp;
            present = mc.getResourceManager().getResource(TEX).isPresent();
        }
        return present;
    }

    /** hauteur destination pour une largeur donnée, dans le ratio de l'image. */
    public static int heightFor(int w) { return Math.max(1, Math.round(w * RATIO)); }

    /**
     * Dessine la barre. {@code (x, y, w)} cadrent l'IMAGE ENTIÈRE (marges
     * transparentes comprises) — la flamme déborde donc naturellement en haut
     * à gauche à l'intérieur de ce cadre, rien n'est rogné.
     *
     * @param frac avancement 0..1 dans le cycle
     * @param alpha opacité globale 0..1
     * @return la hauteur destination effectivement utilisée (0 si rien dessiné)
     */
    public static int draw(DrawContext ctx, int x, int y, int w, float frac, float alpha) {
        if (!present() || w <= 0) return 0;
        int h = heightFor(w);
        float a = MathHelper.clamp(alpha, 0f, 1f);
        if (a <= 0f) return h;

        // 1) passe éteinte : toute l'image, assombrie
        ctx.setShaderColor(DIM_R, DIM_G, DIM_B, a);
        ctx.drawTexture(TEX, x, y, w, h, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // 2) passe allumée : découpe en U de 0 à cutU
        int cutU = Math.round(FILL_U0 + MathHelper.clamp(frac, 0f, 1f) * (FILL_U1 - FILL_U0));
        int cutW = Math.round(cutU * w / (float) IMG_W);
        if (cutW > 0) {
            ctx.setShaderColor(1f, 1f, 1f, a);
            ctx.drawTexture(TEX, x, y, cutW, h, 0, 0, cutU, IMG_H, IMG_W, IMG_H);
        }
        ctx.setShaderColor(1f, 1f, 1f, 1f);
        return h;
    }

    /** centre vertical de l'intérieur rouge, en pixels ÉCRAN. */
    public static float innerCenterY(int y, int w) {
        return y + (BAR_V0 + BAR_V1) / 2f * (w / (float) IMG_W);
    }

    /** abscisse ÉCRAN d'une position {@code u} en pixels source. */
    public static float sx(int x, int w, int u) {
        return x + u * (w / (float) IMG_W);
    }
}
