package gg.echelon.harbor.client.render;

import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

/**
 * MODÈLES 3D TEXTURÉS des props de dérive — baril, baril verrouillé,
 * luckyblock aquatique, mimic. Zéro bloc vanilla nu : tout est bâti en boîtes
 * UV-mappées sur l'atlas {@code textures/entity/drift_props.png} (grille 8×8 de
 * tuiles 16 px, générée hors ligne).
 *
 * <p>Repère : origine au CENTRE du débris, y = 0 à sa base (même convention que
 * {@link DriftVariantRender}), 1 unité = 1 bloc.</p>
 *
 * <p>Le baril « normal » ({@link #barrel}) est la brique commune du baril
 * standard (variante 1) ET du mimic dormant : les deux doivent être
 * STRICTEMENT indiscernables, c'est tout l'intérêt du piège. Toute retouche
 * doit donc rester dans cette méthode unique.</p>
 */
public final class DriftProps {

    public static final Identifier TEX = Identifier.of("harbor", "textures/entity/drift_props.png");
    private static final int GLOW = 0xF000F0;

    // ── tuiles de l'atlas (colonne, ligne) ──
    private static final int[] STAVE = {0, 0}, HOOP = {1, 0}, LID = {2, 0}, LOCK = {3, 0},
            GOLD = {4, 0}, GOLD_Q = {5, 0}, GOLD_DARK = {6, 0}, TOOTH = {7, 0},
            MAW = {0, 1}, TONGUE = {1, 1}, EYE = {2, 1}, STEEL = {3, 1},
            DARK = {4, 1}, RUST = {5, 1}, GLOW_GOLD = {7, 1};

    private DriftProps() {}

    public static VertexConsumer buffer(VertexConsumerProvider consumers) {
        return consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX));
    }

    // ══ BARIL STANDARD — variante 1 ET mimic dormant (identiques) ═════════

    /** fût bombé, deux cerclages de fer, couvercle en douves. */
    public static void barrel(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.36f, 0.00f, -0.36f, 0.36f, 0.86f, 0.36f, STAVE);   // fût
        box(m, vc, light, -0.40f, 0.20f, -0.40f, 0.40f, 0.64f, 0.40f, STAVE);   // bombement
        box(m, vc, light, -0.42f, 0.08f, -0.42f, 0.42f, 0.17f, 0.42f, HOOP);    // cerclage bas
        box(m, vc, light, -0.42f, 0.68f, -0.42f, 0.42f, 0.77f, 0.42f, HOOP);    // cerclage haut
        box(m, vc, light, -0.34f, 0.86f, -0.34f, 0.34f, 0.92f, 0.34f, LID);     // couvercle
    }

    // ══ BARIL VERROUILLÉ — variante 10 ═══════════════════════════════════

    /** bois délavé, TROIS cerclages d'acier + croisillons verticaux + gros cadenas. */
    public static void lockedBarrel(MatrixStack m, VertexConsumer vc, int light) {
        box(m, vc, light, -0.36f, 0.00f, -0.36f, 0.36f, 0.86f, 0.36f, RUST);
        box(m, vc, light, -0.40f, 0.20f, -0.40f, 0.40f, 0.64f, 0.40f, RUST);
        box(m, vc, light, -0.43f, 0.05f, -0.43f, 0.43f, 0.15f, 0.43f, STEEL);
        box(m, vc, light, -0.43f, 0.37f, -0.43f, 0.43f, 0.47f, 0.43f, STEEL);
        box(m, vc, light, -0.43f, 0.70f, -0.43f, 0.43f, 0.80f, 0.43f, STEEL);
        // croisillons verticaux sur les 4 faces (rotation : un seul bloc de code)
        for (int s = 0; s < 4; s++) {
            m.push();
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(s * 90f));
            box(m, vc, light, -0.07f, 0.00f, -0.445f, 0.07f, 0.92f, -0.41f, STEEL);
            m.pop();
        }
        box(m, vc, light, -0.34f, 0.86f, -0.34f, 0.34f, 0.92f, 0.34f, LID);
        // CADENAS : corps bombé + arceau en U, plaqué sur la face avant
        box(m, vc, light, -0.11f, 0.30f, -0.60f, 0.11f, 0.52f, -0.46f, LOCK);
        box(m, vc, light, -0.08f, 0.52f, -0.56f, -0.04f, 0.64f, -0.50f, DARK);
        box(m, vc, light, 0.04f, 0.52f, -0.56f, 0.08f, 0.64f, -0.50f, DARK);
        box(m, vc, light, -0.08f, 0.62f, -0.56f, 0.08f, 0.66f, -0.50f, DARK);
    }

    // ══ LUCKYBLOCK AQUATIQUE — variante 11 ═══════════════════════════════

    /** relief du « ? » : rectangles (x0,y0,x1,y1) en coordonnées de face. */
    private static final float[][] Q_RELIEF = {
            {-0.16f, 0.54f, 0.16f, 0.62f},   // barre haute
            {0.10f, 0.40f, 0.18f, 0.58f},    // descente droite
            {-0.06f, 0.32f, 0.14f, 0.42f},   // retour vers le centre
            {-0.06f, 0.16f, 0.02f, 0.36f},   // hampe
            {-0.06f, 0.02f, 0.02f, 0.09f},   // le point
    };

    /** cube doré biseauté, « ? » gravé sur les 4 faces + relief émissif par-dessus. */
    public static void luckyBlock(MatrixStack m, VertexConsumer vc, int light, float pulse) {
        box(m, vc, light, -0.34f, 0.04f, -0.34f, 0.34f, 0.72f, 0.34f, GOLD_Q);   // cœur gravé
        box(m, vc, light, -0.36f, 0.02f, -0.36f, 0.36f, 0.10f, 0.36f, GOLD_DARK); // socle biseauté
        box(m, vc, light, -0.36f, 0.66f, -0.36f, 0.36f, 0.74f, 0.36f, GOLD_DARK); // chapeau biseauté
        for (int s = 0; s < 4; s++) {                                             // arêtes verticales
            m.push();
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(s * 90f));
            box(m, vc, light, 0.30f, 0.04f, -0.36f, 0.38f, 0.72f, -0.30f, GOLD_DARK);
            m.pop();
        }
        // le « ? » EN RELIEF, émissif et pulsant : lisible de loin, de nuit
        int lit = pulse > 0.5f ? GLOW : light;
        for (int s = 0; s < 4; s++) {
            m.push();
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(s * 90f));
            for (float[] r : Q_RELIEF) {
                box(m, vc, lit, r[0], r[1] - 0.04f, -0.40f, r[2], r[3] - 0.04f, -0.34f, GLOW_GOLD);
            }
            m.pop();
        }
    }

    // ══ MIMIC RÉVÉLÉ ═════════════════════════════════════════════════════

    /**
     * Baril « ouvert » sur une gueule : le couvercle bascule vers l'arrière,
     * deux rangées de dents, gorge rouge, langue, deux yeux.
     *
     * @param open 0 = fermé (indiscernable d'un baril), 1 = gueule grande ouverte
     * @param chomp oscillation de mastication (0..1)
     */
    public static void mimic(MatrixStack m, VertexConsumer vc, int light, float open, float chomp) {
        barrel(m, vc, light);   // le corps reste EXACTEMENT le baril d'origine
        if (open <= 0.001f) return;

        float ang = 78f * open * (0.85f + 0.15f * chomp);

        // gorge : visible seulement quand ça s'ouvre
        box(m, vc, light, -0.30f, 0.80f, -0.30f, 0.30f, 0.88f, 0.30f, MAW);
        box(m, vc, light, -0.22f, 0.84f, -0.06f, 0.22f, 0.90f, 0.26f, TONGUE);

        // mâchoire supérieure = le couvercle, sur charnière arrière
        m.push();
        m.translate(0, 0.88f, 0.34f);
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-ang));
        m.translate(0, -0.88f, -0.34f);
        box(m, vc, light, -0.34f, 0.86f, -0.34f, 0.34f, 0.94f, 0.34f, LID);
        for (int i = 0; i < 5; i++) {                                    // dents du haut
            float x = -0.28f + i * 0.14f;
            box(m, vc, light, x, 0.74f, -0.33f, x + 0.09f, 0.86f, -0.25f, TOOTH);
        }
        // yeux : ils n'apparaissent QUE réveillé
        box(m, vc, GLOW, -0.24f, 0.88f, -0.36f, -0.10f, 0.94f, -0.32f, EYE);
        box(m, vc, GLOW, 0.10f, 0.88f, -0.36f, 0.24f, 0.94f, -0.32f, EYE);
        m.pop();

        for (int i = 0; i < 5; i++) {                                    // dents du bas
            float x = -0.28f + i * 0.14f;
            box(m, vc, light, x, 0.80f, -0.33f, x + 0.09f, 0.92f, -0.25f, TOOTH);
        }
    }

    // ══ primitives texturées ═════════════════════════════════════════════

    /** boîte pleine UV-mappée : la tuile couvre chaque face, ombrage doux par face. */
    public static void box(MatrixStack m, VertexConsumer vc, int light,
                           float x0, float y0, float z0, float x1, float y1, float z1, int[] tile) {
        float u0 = tile[0] / 8f, v0 = tile[1] / 8f, u1 = u0 + 1 / 8f, v1 = v0 + 1 / 8f;
        // marge d'un demi-texel : évite le bleeding entre tuiles voisines de l'atlas
        u0 += 0.0005f; v0 += 0.0005f; u1 -= 0.0005f; v1 -= 0.0005f;
        Matrix4f mat = m.peek().getPositionMatrix();
        MatrixStack.Entry e = m.peek();
        quad(vc, mat, e, light, 1.00f, 0, 1, 0, u0, v0, u1, v1,
                x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
        quad(vc, mat, e, light, 0.50f, 0, -1, 0, u0, v0, u1, v1,
                x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        quad(vc, mat, e, light, 0.82f, 0, 0, -1, u0, v0, u1, v1,
                x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
        quad(vc, mat, e, light, 0.82f, 0, 0, 1, u0, v0, u1, v1,
                x1, y0, z1, x1, y1, z1, x0, y1, z1, x0, y0, z1);
        quad(vc, mat, e, light, 0.66f, -1, 0, 0, u0, v0, u1, v1,
                x0, y0, z1, x0, y1, z1, x0, y1, z0, x0, y0, z0);
        quad(vc, mat, e, light, 0.66f, 1, 0, 0, u0, v0, u1, v1,
                x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
    }

    private static void quad(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry e, int light,
                             float shade, float nx, float ny, float nz,
                             float u0, float v0, float u1, float v1,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz) {
        int c = (int) (255 * shade);
        vert(vc, mat, e, light, c, nx, ny, nz, ax, ay, az, u0, v1);
        vert(vc, mat, e, light, c, nx, ny, nz, bx, by, bz, u1, v1);
        vert(vc, mat, e, light, c, nx, ny, nz, cx, cy, cz, u1, v0);
        vert(vc, mat, e, light, c, nx, ny, nz, dx, dy, dz, u0, v0);
    }

    private static void vert(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry e, int light,
                             int c, float nx, float ny, float nz,
                             float x, float y, float z, float u, float v) {
        vc.vertex(mat, x, y, z).color(c, c, c, 255).texture(u, v)
          .overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, nx, ny, nz);
    }
}
