package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.DarkBeaconBlockEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

/**
 * PHARE D'OMBRE — pendant visuel du {@link LighthouseRenderer}, construit sur
 * le même principe (base MODEL + tour en quads texturés dessinés ici) mais avec
 * une signature opposée :
 * <ul>
 *   <li>fût en prisme 8 faces de deepslate veiné ({@code dark_beacon_side}) ;</li>
 *   <li>cage translucide et cristal d'améthyste ({@code dark_beacon_crystal}),
 *       le cristal tourne LENTEMENT et à CONTRE-SENS de la lanterne du phare
 *       lumineux — on distingue les deux tours du premier coup d'œil ;</li>
 *   <li>pas de faisceau : une NAPPE D'OMBRE au sol, disque translucide sombre
 *       de {@link DarkBeaconBlockEntity#RADIUS} blocs, qui pulse et tourne. Son
 *       opacité suit le nombre de victimes synchronisé par le BlockEntity.</li>
 * </ul>
 * Comme pour le phare lumineux, l'animation est câblée sur l'horloge RÉELLE
 * ({@link Util#getMeasuringTimeMs()}) et pas sur le temps du monde.
 */
public class DarkBeaconRenderer implements BlockEntityRenderer<DarkBeaconBlockEntity> {

    private static final Identifier TEX_SIDE =
            Identifier.of("harbor", "textures/block/dark_beacon_side.png");
    private static final Identifier TEX_TOP =
            Identifier.of("harbor", "textures/block/dark_beacon_top.png");
    private static final Identifier TEX_CRYSTAL =
            Identifier.of("harbor", "textures/block/dark_beacon_crystal.png");
    private static final Identifier TEX_HALO =
            Identifier.of("harbor", "textures/block/dark_beacon_halo.png");

    /** segments du disque d'ombre (assez pour que le bord ne fasse pas polygone). */
    private static final int HALO_SEGMENTS = 48;

    @Override public boolean rendersOutsideBoundingBox(DarkBeaconBlockEntity be) { return true; }
    @Override public int getRenderDistance() { return 96; }

    @Override
    public void render(DarkBeaconBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        boolean lit = be.lit();
        float t = (Util.getMeasuringTimeMs() % 600_000L) * 0.001f;
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * (lit ? 1.6f : 0.8f));

        // ── fût de deepslate : prisme 8 faces en 2 segments ──
        VertexConsumer side = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_SIDE));
        prism(matrices, side, 1.0f, 2.1f, 0.3125f, 255, 255, 255, 255, light, overlay);
        prism(matrices, side, 2.1f, 3.2f, 0.3125f, 255, 255, 255, 255, light, overlay);

        // ── cage à cristal : translucide, teintée violet, plus dense si nourrie ──
        VertexConsumer cage = consumers.getBuffer(RenderLayer.getEntityTranslucent(TEX_CRYSTAL));
        box(matrices, cage, 0.125f, 3.2f, 0.875f, 4.05f,
                lit ? 190 : 120, lit ? 120 : 100, 255, lit ? 130 : 80, light, overlay);

        // ── chapeau ──
        VertexConsumer top = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_TOP));
        box(matrices, top, 0.0625f, 4.05f, 0.9375f, 4.15f, 255, 255, 255, 255, light, overlay);

        // ── cristal : rotation lente à CONTRE-SENS du phare lumineux ──
        float angle = -t * (lit ? 22f : 7f);
        matrices.push();
        matrices.translate(0.5, 0, 0.5);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(angle));
        matrices.translate(-0.5, 0, -0.5);
        VertexConsumer core = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_CRYSTAL));
        int cr = lit ? 210 : 110, cg = lit ? 110 : 90, cb = 255;
        // deux blocs empilés en sablier : le cristal a une silhouette, pas un cube
        box(matrices, core, 0.34f, 3.32f, 0.66f, 3.62f, cr, cg, cb, 255, light, overlay);
        box(matrices, core, 0.40f, 3.62f, 0.60f, 3.94f, cr, cg, cb, 255, light, overlay);
        matrices.pop();

        // ── LA NAPPE D'OMBRE : disque au sol, pas de faisceau ──
        // intensité = veilleuse / nourri, puis bonus par victime drainée : on
        // VOIT au loin que la nappe mord quelque chose.
        float base = lit ? 0.85f : 0.45f;
        float bite = Math.min(1f, be.victims() / 10f);
        int alpha = (int) ((lit ? 120 : 55) + 70 * bite + 26 * pulse);
        float radius = DarkBeaconBlockEntity.RADIUS * base * (0.94f + 0.06f * pulse);

        matrices.push();
        matrices.translate(0.5, 0.06, 0.5);          // juste au-dessus du sol du bloc
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(t * 6f));
        VertexConsumer halo = consumers.getBuffer(RenderLayer.getEntityTranslucent(TEX_HALO));
        disc(matrices, halo, radius, 40, 12, 70, alpha, light, overlay);
        matrices.pop();

        // second disque plus serré, contre-rotatif : la nappe « respire »
        matrices.push();
        matrices.translate(0.5, 0.10, 0.5);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-t * 11f));
        VertexConsumer halo2 = consumers.getBuffer(RenderLayer.getEntityTranslucent(TEX_HALO));
        disc(matrices, halo2, radius * (0.52f + 0.08f * pulse), 90, 30, 150,
                (int) (alpha * 0.75f), light, overlay);
        matrices.pop();
    }

    /** disque horizontal texturé (uv polaire → carré 0..1), dessiné recto-verso. */
    private static void disc(MatrixStack ms, VertexConsumer buf, float r, int cr, int cg, int cb,
                             int ca, int light, int overlay) {
        MatrixStack.Entry entry = ms.peek();
        Matrix4f m = entry.getPositionMatrix();
        for (int i = 0; i < HALO_SEGMENTS; i++) {
            double a0 = Math.PI * 2 * i / HALO_SEGMENTS;
            double a1 = Math.PI * 2 * (i + 1) / HALO_SEGMENTS;
            float x0 = (float) (Math.cos(a0) * r), z0 = (float) (Math.sin(a0) * r);
            float x1 = (float) (Math.cos(a1) * r), z1 = (float) (Math.sin(a1) * r);
            float u0 = 0.5f + (float) Math.cos(a0) * 0.5f, v0 = 0.5f + (float) Math.sin(a0) * 0.5f;
            float u1 = 0.5f + (float) Math.cos(a1) * 0.5f, v1 = 0.5f + (float) Math.sin(a1) * 0.5f;
            // quad dégénéré (centre compté deux fois) : la face est un triangle
            v(buf, m, entry, 0, 0, 0.5f, 0.5f, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, x0, z0, u0, v0, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, x1, z1, u1, v1, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, 0, 0, 0.5f, 0.5f, cr, cg, cb, ca, light, overlay);
            // verso (le layer translucide peut culler : on assure les deux sens)
            v(buf, m, entry, 0, 0, 0.5f, 0.5f, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, x1, z1, u1, v1, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, x0, z0, u0, v0, cr, cg, cb, ca, light, overlay);
            v(buf, m, entry, 0, 0, 0.5f, 0.5f, cr, cg, cb, ca, light, overlay);
        }
    }

    private static void v(VertexConsumer buf, Matrix4f m, MatrixStack.Entry entry,
                          float x, float z, float u, float vv,
                          int cr, int cg, int cb, int ca, int light, int overlay) {
        buf.vertex(m, x, 0f, z).color(cr, cg, cb, ca).texture(u, vv)
                .overlay(overlay).light(light).normal(entry, 0, 1, 0);
    }

    /** prisme vertical à 8 faces centré dans le bloc, uv 0..1 par face. */
    private static void prism(MatrixStack ms, VertexConsumer buf, float y0, float y1, float r,
                              int cr, int cg, int cb, int ca, int light, int overlay) {
        for (int i = 0; i < 8; i++) {
            double a0 = Math.PI * 2 * i / 8, a1 = Math.PI * 2 * (i + 1) / 8;
            float x0 = 0.5f + (float) (Math.sin(a0) * r), z0 = 0.5f + (float) (Math.cos(a0) * r);
            float x1 = 0.5f + (float) (Math.sin(a1) * r), z1 = 0.5f + (float) (Math.cos(a1) * r);
            float nx = (float) Math.sin((a0 + a1) / 2), nz = (float) Math.cos((a0 + a1) / 2);
            quad(ms, buf, x0, y1, z0, x1, y1, z1, x1, y0, z1, x0, y0, z0,
                    nx, 0, nz, cr, cg, cb, ca, light, overlay);
        }
    }

    /** boîte texturée pleine (6 faces, uv 0..1 par face). */
    private static void box(MatrixStack ms, VertexConsumer buf, float lo, float y0, float hi, float y1,
                            int cr, int cg, int cb, int ca, int light, int overlay) {
        quad(ms, buf, lo, y1, lo, hi, y1, lo, hi, y0, lo, lo, y0, lo, 0, 0, -1, cr, cg, cb, ca, light, overlay);
        quad(ms, buf, hi, y1, hi, lo, y1, hi, lo, y0, hi, hi, y0, hi, 0, 0, 1, cr, cg, cb, ca, light, overlay);
        quad(ms, buf, lo, y1, hi, lo, y1, lo, lo, y0, lo, lo, y0, hi, -1, 0, 0, cr, cg, cb, ca, light, overlay);
        quad(ms, buf, hi, y1, lo, hi, y1, hi, hi, y0, hi, hi, y0, lo, 1, 0, 0, cr, cg, cb, ca, light, overlay);
        quad(ms, buf, lo, y1, lo, lo, y1, hi, hi, y1, hi, hi, y1, lo, 0, 1, 0, cr, cg, cb, ca, light, overlay);
        quad(ms, buf, lo, y0, hi, lo, y0, lo, hi, y0, lo, hi, y0, hi, 0, -1, 0, cr, cg, cb, ca, light, overlay);
    }

    /** quad texturé uv (0,0)-(1,1), sommets haut-g → haut-d → bas-d → bas-g. */
    private static void quad(MatrixStack ms, VertexConsumer buf,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float nx, float ny, float nz,
                             int cr, int cg, int cb, int ca, int light, int overlay) {
        MatrixStack.Entry entry = ms.peek();
        Matrix4f m = entry.getPositionMatrix();
        buf.vertex(m, ax, ay, az).color(cr, cg, cb, ca).texture(0, 0)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, bx, by, bz).color(cr, cg, cb, ca).texture(1, 0)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, cx, cy, cz).color(cr, cg, cb, ca).texture(1, 1)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
        buf.vertex(m, dx, dy, dz).color(cr, cg, cb, ca).texture(0, 1)
                .overlay(overlay).light(light).normal(entry, nx, ny, nz);
    }
}
