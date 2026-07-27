package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.LighthouseBlockEntity;
import net.minecraft.client.render.OverlayTexture;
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
 * PHARE DÉFENSIF — le bloc de base est un MODEL classique (déjà sur les
 * textures harbor), le reste de la tour est dessiné ici en quads texturés sur
 * les textures dédiées {@code lighthouse_side/top/bottom} :
 * <ul>
 *   <li>fût cylindrique approximé en prisme à 8 faces (texture side) ;</li>
 *   <li>cage vitrée translucide au sommet, toit texturé ;</li>
 *   <li>LANTERNE ROTATIVE émissive (fullbright quand le phare est nourri) —
 *       angle sur l'horloge RÉELLE ({@link Util#getMeasuringTimeMs()}), PAS le
 *       temps du monde : celui-ci est arbitraire/figé dans les mondes-radeau
 *       Fantasy (même bug que le tick serveur) ;</li>
 *   <li>FAISCEAU quand une cible est verrouillée : id d'entité synchronisé par
 *       le NBT du BlockEntity, deux quads croisés additifs (layer lightning).</li>
 * </ul>
 */
public class LighthouseRenderer implements BlockEntityRenderer<LighthouseBlockEntity> {

    private static final int FULLBRIGHT = 0xF000F0;
    private static final Identifier TEX_SIDE =
            Identifier.of("harbor", "textures/block/lighthouse_side.png");
    private static final Identifier TEX_TOP =
            Identifier.of("harbor", "textures/block/lighthouse_top.png");

    @Override public boolean rendersOutsideBoundingBox(LighthouseBlockEntity be) { return true; }
    @Override public int getRenderDistance() { return 96; }

    @Override
    public void render(LighthouseBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        var world = be.getWorld();
        boolean lit = be.lit();

        // ── fût : prisme 8 faces en 2 segments (limite l'étirement vertical) ──
        VertexConsumer side = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_SIDE));
        prism(matrices, side, 1.0f, 2.25f, 0.3125f, 255, 255, 255, 255, light, overlay);
        prism(matrices, side, 2.25f, 3.5f, 0.3125f, 255, 255, 255, 255, light, overlay);

        // ── cage vitrée translucide (blanc laiteux, fullbright si nourrie) ──
        VertexConsumer glass = consumers.getBuffer(RenderLayer.getEntityTranslucent(TEX_SIDE));
        box(matrices, glass, 0.125f, 3.5f, 0.875f, 4.375f, 255, 255, 255, 100,
                lit ? FULLBRIGHT : light, overlay);

        // ── toit ──
        VertexConsumer top = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_TOP));
        box(matrices, top, 0.0625f, 4.375f, 0.9375f, 4.5f, 255, 255, 255, 255, light, overlay);

        // ── lanterne rotative — horloge réelle, fluide même monde figé ──
        float speed = lit ? 40f : 10f;                       // degrés / seconde
        float angle = (Util.getMeasuringTimeMs() % 3_600_000L) * 0.001f * speed;
        matrices.push();
        matrices.translate(0.5, 0, 0.5);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(angle));
        matrices.translate(-0.5, 0, -0.5);
        box(matrices, top, 0.32f, 3.65f, 0.68f, 4.15f,
                lit ? 255 : 120, lit ? 240 : 120, lit ? 170 : 120, 255,
                lit ? FULLBRIGHT : light, overlay);
        matrices.pop();

        // ── faisceau : uniquement si nourri + cible verrouillée ──
        if (!lit || !be.hasTarget() || world == null) return;
        Entity e = world.getEntityById(be.targetId());
        if (!(e instanceof LivingEntity target) || !target.isAlive()) return;

        Vec3d origin = new Vec3d(be.getPos().getX() + 0.5,
                be.getPos().getY() + LighthouseBlockEntity.LANTERN_Y - 0.5,
                be.getPos().getZ() + 0.5);
        Vec3d aim = target.getLerpedPos(tickDelta).add(0, target.getHeight() * 0.5, 0);
        // coordonnées locales au bloc (l'origine du MatrixStack = coin du bloc)
        Vec3d from = new Vec3d(0.5, LighthouseBlockEntity.LANTERN_Y - 0.5, 0.5);
        Vec3d to = from.add(aim.subtract(origin));

        VertexConsumer buf = consumers.getBuffer(RenderLayer.getLightning());
        Matrix4f m = matrices.peek().getPositionMatrix();
        // cœur blanc-doré serré + halo doux
        drawBeam(buf, m, from, to, 0.10f, 255, 244, 200, 190);
        drawBeam(buf, m, from, to, 0.26f, 255, 220, 140, 55);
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
        quad(ms, buf, lo, y1, lo, hi, y1, lo, hi, y0, lo, lo, y0, lo, 0, 0, -1, cr, cg, cb, ca, light, overlay); // nord
        quad(ms, buf, hi, y1, hi, lo, y1, hi, lo, y0, hi, hi, y0, hi, 0, 0, 1, cr, cg, cb, ca, light, overlay);  // sud
        quad(ms, buf, lo, y1, hi, lo, y1, lo, lo, y0, lo, lo, y0, hi, -1, 0, 0, cr, cg, cb, ca, light, overlay); // ouest
        quad(ms, buf, hi, y1, lo, hi, y1, hi, hi, y0, hi, hi, y0, lo, 1, 0, 0, cr, cg, cb, ca, light, overlay);  // est
        quad(ms, buf, lo, y1, lo, lo, y1, hi, hi, y1, hi, hi, y1, lo, 0, 1, 0, cr, cg, cb, ca, light, overlay);  // dessus
        quad(ms, buf, lo, y0, hi, lo, y0, lo, hi, y0, lo, hi, y0, hi, 0, -1, 0, cr, cg, cb, ca, light, overlay); // dessous
    }

    /** quad texturé uv (0,0)-(1,1), 4 sommets dans l'ordre haut-g → haut-d → bas-d → bas-g. */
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
        // recto puis verso (le layer lightning est additif, pas de z-fight visible)
        vert(buf, m, from.add(off), r, g, b, a);
        vert(buf, m, to.add(off), r, g, b, a);
        vert(buf, m, to.subtract(off), r, g, b, a);
        vert(buf, m, from.subtract(off), r, g, b, a);
        vert(buf, m, from.subtract(off), r, g, b, a);
        vert(buf, m, to.subtract(off), r, g, b, a);
        vert(buf, m, to.add(off), r, g, b, a);
        vert(buf, m, from.add(off), r, g, b, a);
    }

    private static void vert(VertexConsumer buf, Matrix4f m, Vec3d p, int r, int g, int b, int a) {
        buf.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
    }
}
