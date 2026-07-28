package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.DarkBeaconBlockEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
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
 *   <li>FAISCEAU quand une cible est verrouillée — même câblage que le phare
 *       lumineux (id d'entité synchronisé par le NBT, {@code getEntityById} +
 *       {@code getLerpedPos}, deux quads croisés additifs sur le layer
 *       lightning) mais en <b>violet sombre</b> au lieu du blanc-doré : on
 *       distingue au premier coup d'œil lequel des deux phares tire ;</li>
 *   <li><b>aucun disque au sol</b> : il y en avait deux, contre-rotatifs, retirés
 *       parce qu'ils polluaient la vue en permanence sans rien apprendre. Un phare
 *       mono-cible n'a rien à signaler au sol — le rayon dit qu'il tire et sur qui,
 *       les particules de marque disent qui est affaibli.</li>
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

        // ── PAS de disque d'ombre au sol ──────────────────────────────────
        // Il y en avait deux, contre-rotatifs. Retirés à la demande du patron :
        // visuellement pénibles. Un phare mono-cible n'a rien à signaler au sol —
        // le rayon dit déjà qu'il tire et sur qui, et les particules de marque
        // disent qui est affaibli. Une nappe permanente sous les pieds n'apporte
        // aucune information et pollue la vue en permanence, y compris quand la
        // tour ne fait rien. NE PAS LES REMETTRE sans une raison fonctionnelle.

        // ── LE RAYON D'OMBRE : même pattern que le phare lumineux, teinte opposée ──
        var world = be.getWorld();
        if (!be.hasTarget() || world == null) return;
        Entity e = world.getEntityById(be.targetId());
        if (!(e instanceof LivingEntity target) || !target.isAlive()) return;

        Vec3d origin = new Vec3d(be.getPos().getX() + 0.5,
                be.getPos().getY() + DarkBeaconBlockEntity.CRYSTAL_Y - 0.5,
                be.getPos().getZ() + 0.5);
        Vec3d aim = target.getLerpedPos(tickDelta).add(0, target.getHeight() * 0.5, 0);
        // coordonnées locales au bloc (l'origine du MatrixStack = coin du bloc)
        Vec3d from = new Vec3d(0.5, DarkBeaconBlockEntity.CRYSTAL_Y - 0.5, 0.5);
        Vec3d to = from.add(aim.subtract(origin));

        VertexConsumer beam = consumers.getBuffer(RenderLayer.getLightning());
        Matrix4f bm = matrices.peek().getPositionMatrix();
        // le layer lightning est ADDITIF : un violet sombre y reste sombre à
        // l'écran tant qu'on garde le bleu dominant et l'alpha bas. Cœur améthyste
        // serré + halo indigo diffus (le lumineux, lui, est blanc-doré large).
        drawBeam(beam, bm, from, to, 0.09f, 178, 96, 255, 170);
        drawBeam(beam, bm, from, to, 0.24f, 96, 32, 160, 60);
    }

    /** deux quads croisés le long du rayon (dessinés recto-verso). */
    private static void drawBeam(VertexConsumer buf, Matrix4f m, Vec3d from, Vec3d to,
                                 float halfWidth, int r, int g, int b, int a) {
        Vec3d dir = to.subtract(from);
        if (dir.lengthSquared() < 1.0e-4) return;
        Vec3d n = dir.normalize();
        // deux perpendiculaires stables (croix avec l'axe le moins aligné)
        Vec3d ref = Math.abs(n.y) > 0.9 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        Vec3d p1 = n.crossProduct(ref).normalize().multiply(halfWidth);
        Vec3d p2 = n.crossProduct(p1).normalize().multiply(halfWidth);
        beamQuad(buf, m, from, to, p1, r, g, b, a);
        beamQuad(buf, m, from, to, p2, r, g, b, a);
    }

    private static void beamQuad(VertexConsumer buf, Matrix4f m, Vec3d from, Vec3d to,
                                 Vec3d off, int r, int g, int b, int a) {
        beamVert(buf, m, from.add(off), r, g, b, a);
        beamVert(buf, m, to.add(off), r, g, b, a);
        beamVert(buf, m, to.subtract(off), r, g, b, a);
        beamVert(buf, m, from.subtract(off), r, g, b, a);
        beamVert(buf, m, from.subtract(off), r, g, b, a);
        beamVert(buf, m, to.subtract(off), r, g, b, a);
        beamVert(buf, m, to.add(off), r, g, b, a);
        beamVert(buf, m, from.add(off), r, g, b, a);
    }

    private static void beamVert(VertexConsumer buf, Matrix4f m, Vec3d p, int r, int g, int b, int a) {
        buf.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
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
