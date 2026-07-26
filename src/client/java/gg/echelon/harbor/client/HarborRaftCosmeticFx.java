package gg.echelon.harbor.client;

import net.minecraft.client.render.VertexConsumer;
import org.joml.Matrix4f;

/**
 * Géométrie des cosmétiques de RADEAU dessinés dans le renderer (drapeau sur
 * mât + teinte de pont). Cubes/quads colorés double-face sur la couche
 * {@code RenderLayer.getLightning()} (position + couleur), gabarit
 * {@code AquaticFinsFeature}. Repère : frame de pont incliné du radeau.
 */
public final class HarborRaftCosmeticFx {

    private HarborRaftCosmeticFx() {}

    /** mât fin (bois sombre) montant de (x,y,z) sur une hauteur donnée. */
    public static void pole(VertexConsumer vc, Matrix4f m, float x, float y, float z, float height) {
        box(vc, m, x - 0.04f, y, z - 0.04f, x + 0.04f, y + height, z + 0.04f,
                0.30f, 0.22f, 0.14f, 1f);
    }

    /** toile ondulante : bande de quads dont l'ondulation suit sin(temps). */
    public static void flag(VertexConsumer vc, Matrix4f m, float x, float y, float z,
                            float r, float g, float b, float time) {
        int seg = 6;
        float w = 0.9f, h = 0.5f;
        float px = x, pz = z;
        for (int i = 0; i < seg; i++) {
            float t0 = i / (float) seg, t1 = (i + 1) / (float) seg;
            float x0 = x + t0 * w, x1 = x + t1 * w;
            float z0 = z + (float) Math.sin(time * 3f + t0 * 6.5f) * 0.12f * t0;
            float z1 = z + (float) Math.sin(time * 3f + t1 * 6.5f) * 0.12f * t1;
            quad(vc, m, x0, y, z0, x1, y, z1, x1, y - h, z1, x0, y - h, z0, r, g, b, 1f);
        }
    }

    /** teinte de pont : dalle translucide colorée posée juste au-dessus du pont. */
    public static void tint(VertexConsumer vc, Matrix4f m, float r, float g, float b) {
        float y = 1.02f, s = 2.6f;
        quad(vc, m, -s, y, -s, s, y, -s, s, y, s, -s, y, s, r, g, b, 0.28f);
    }

    private static void box(VertexConsumer vc, Matrix4f m, float x0, float y0, float z0,
                            float x1, float y1, float z1, float r, float g, float b, float a) {
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, a);
        quad(vc, m, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, r, g, b, a);
        quad(vc, m, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, r, g, b, a);
        quad(vc, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, a);
        quad(vc, m, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, r, g, b, a);
        quad(vc, m, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, a);
    }

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
    }
}
