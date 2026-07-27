package gg.echelon.harbor.client.render;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;

/**
 * Petite boîte à outils géométrique partagée par les BER des machines
 * d'automatisation (foreuse / concasseur / scie) : boîtes, prismes et disques
 * texturés, uv 0..1 par face — même approche que {@code LighthouseRenderer},
 * factorisée parce que trois machines en ont besoin.
 *
 * <p>Tout est dessiné dans l'espace LOCAL du bloc (0..1). Les pièces qui
 * tournent autour d'un autre axe que Y sont obtenues en faisant pivoter le
 * {@link MatrixStack} avant l'appel — les primitives, elles, restent alignées
 * sur Y.</p>
 */
public final class MachineParts {

    private MachineParts() {}

    /** boîte texturée pleine, 6 faces, uv 0..1 par face. */
    public static void box(MatrixStack ms, VertexConsumer buf,
                           float x0, float y0, float z0, float x1, float y1, float z1,
                           int r, int g, int b, int a, int light, int overlay) {
        quad(ms, buf, x0, y1, z0, x1, y1, z0, x1, y0, z0, x0, y0, z0, 0, 0, -1, r, g, b, a, light, overlay);
        quad(ms, buf, x1, y1, z1, x0, y1, z1, x0, y0, z1, x1, y0, z1, 0, 0, 1, r, g, b, a, light, overlay);
        quad(ms, buf, x0, y1, z1, x0, y1, z0, x0, y0, z0, x0, y0, z1, -1, 0, 0, r, g, b, a, light, overlay);
        quad(ms, buf, x1, y1, z0, x1, y1, z1, x1, y0, z1, x1, y0, z0, 1, 0, 0, r, g, b, a, light, overlay);
        quad(ms, buf, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, 0, 1, 0, r, g, b, a, light, overlay);
        quad(ms, buf, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1, 0, -1, 0, r, g, b, a, light, overlay);
    }

    /**
     * PRISME vertical à {@code seg} faces (approximation d'un cylindre),
     * capuchonné aux deux bouts. Axe = Y ; pour un cylindre horizontal, faire
     * pivoter le MatrixStack de 90° avant l'appel.
     */
    public static void cylinder(MatrixStack ms, VertexConsumer buf,
                                float cx, float cz, float y0, float y1, float radius, int seg,
                                int r, int g, int b, int a, int light, int overlay) {
        for (int i = 0; i < seg; i++) {
            double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
            float x0 = cx + (float) (Math.sin(a0) * radius), z0 = cz + (float) (Math.cos(a0) * radius);
            float x1 = cx + (float) (Math.sin(a1) * radius), z1 = cz + (float) (Math.cos(a1) * radius);
            float nx = (float) Math.sin((a0 + a1) / 2), nz = (float) Math.cos((a0 + a1) / 2);
            quad(ms, buf, x0, y1, z0, x1, y1, z1, x1, y0, z1, x0, y0, z0,
                    nx, 0, nz, r, g, b, a, light, overlay);
        }
        disc(ms, buf, cx, y1, cz, radius, seg, true, r, g, b, a, light, overlay);
        disc(ms, buf, cx, y0, cz, radius, seg, false, r, g, b, a, light, overlay);
    }

    /**
     * DISQUE plat (normale ±Y) en éventail de {@code seg} quads dégénérés —
     * base de la lame de scie et des capuchons de cylindre.
     */
    public static void disc(MatrixStack ms, VertexConsumer buf,
                            float cx, float cy, float cz, float radius, int seg, boolean up,
                            int r, int g, int b, int a, int light, int overlay) {
        float ny = up ? 1 : -1;
        for (int i = 0; i < seg; i++) {
            double a0 = Math.PI * 2 * i / seg, a1 = Math.PI * 2 * (i + 1) / seg;
            if (!up) { double t = a0; a0 = a1; a1 = t; }        // ordre inversé : face visible dessous
            float x0 = cx + (float) (Math.sin(a0) * radius), z0 = cz + (float) (Math.cos(a0) * radius);
            float x1 = cx + (float) (Math.sin(a1) * radius), z1 = cz + (float) (Math.cos(a1) * radius);
            quad(ms, buf, cx, cy, cz, x0, cy, z0, x1, cy, z1, cx, cy, cz,
                    0, ny, 0, r, g, b, a, light, overlay);
        }
    }

    /** quad texturé uv (0,0)-(1,1), sommets dans l'ordre haut-g → haut-d → bas-d → bas-g. */
    public static void quad(MatrixStack ms, VertexConsumer buf,
                            float ax, float ay, float az, float bx, float by, float bz,
                            float cx, float cy, float cz, float dx, float dy, float dz,
                            float nx, float ny, float nz,
                            int r, int g, int b, int a, int light, int overlay) {
        MatrixStack.Entry entry = ms.peek();
        Matrix4f m = entry.getPositionMatrix();
        buf.vertex(m, ax, ay, az).color(r, g, b, a).texture(0, 0)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, bx, by, bz).color(r, g, b, a).texture(1, 0)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a).texture(1, 1)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a).texture(0, 1)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
    }
}
