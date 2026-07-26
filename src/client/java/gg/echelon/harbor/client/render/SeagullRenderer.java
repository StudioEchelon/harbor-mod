package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.SeagullEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

/**
 * MOUETTE low-poly en quads solides (zéro texture, comme SubmarineRenderer) :
 * corps blanc, tête blanche, bec orange, ailes GRISES qui battent
 * (rotation Z sinusoïdale, cadence liée à la vitesse). Ombrage baké par face.
 */
public class SeagullRenderer extends EntityRenderer<SeagullEntity> {

    private static final Identifier TEX = Identifier.of("minecraft", "textures/misc/white.png");

    public SeagullRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.3f;
    }

    @Override
    public void render(SeagullEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();
        matrices.translate(0, 0.25f, 0);   // centre du corps

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pitch * 0.6f));

        // battement d'ailes : sinusoïde, plus rapide quand elle accélère
        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 0.7;
        float spd = (float) e.getVelocity().length();
        float flap = (float) Math.sin(t * (8f + spd * 18f)) * (28f + spd * 30f);

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getDebugQuads());
        Matrix4f m = matrices.peek().getPositionMatrix();

        // couleurs
        float wr = 0.96f, wg = 0.96f, wb = 0.94f;   // blanc cassé (corps/tête)
        float gr = 0.62f, gg = 0.64f, gb = 0.67f;   // gris (ailes)

        // CORPS (avant vers +Z), queue effilée derrière
        box(vc, m, -0.14f, -0.10f, -0.24f, 0.14f, 0.08f, 0.22f, wr, wg, wb);
        box(vc, m, -0.07f, -0.04f, -0.40f, 0.07f, 0.05f, -0.24f, gr * 1.1f, gg * 1.1f, gb * 1.1f);
        // TÊTE + BEC orange
        box(vc, m, -0.09f, 0.02f, 0.22f, 0.09f, 0.20f, 0.40f, wr, wg, wb);
        box(vc, m, -0.03f, 0.07f, 0.40f, 0.03f, 0.13f, 0.54f, 0.95f, 0.55f, 0.12f);

        // AILES : pivot à l'épaule, rotation Z sinusoïdale opposée
        wing(matrices, vc, flap, 1, gr, gg, gb);
        wing(matrices, vc, flap, -1, gr, gg, gb);

        matrices.pop();
    }

    /** une aile grise : pivot à l'épaule (±0.14), s'étend vers l'extérieur. */
    private static void wing(MatrixStack matrices, VertexConsumer vc, float flap, int side,
                             float r, float g, float b) {
        matrices.push();
        matrices.translate(side * 0.14f, 0.06f, 0.0f);
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(flap * -side));
        Matrix4f m = matrices.peek().getPositionMatrix();
        // segment interne + bout d'aile plus fin
        if (side > 0) {
            box(vc, m, 0f, -0.015f, -0.14f, 0.34f, 0.015f, 0.14f, r, g, b);
            box(vc, m, 0.34f, -0.012f, -0.10f, 0.55f, 0.012f, 0.10f, r * 0.88f, g * 0.88f, b * 0.88f);
        } else {
            box(vc, m, -0.34f, -0.015f, -0.14f, 0f, 0.015f, 0.14f, r, g, b);
            box(vc, m, -0.55f, -0.012f, -0.10f, -0.34f, 0.012f, 0.10f, r * 0.88f, g * 0.88f, b * 0.88f);
        }
        matrices.pop();
    }

    /** boîte pleine, ombrage baké par face (dessus clair, dessous sombre). */
    private static void box(VertexConsumer vc, Matrix4f m,
                            float x0, float y0, float z0, float x1, float y1, float z1,
                            float r, float g, float b) {
        quad(vc, m, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, 1.00f);   // +Y
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, 0.55f);   // -Y
        quad(vc, m, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, r, g, b, 0.80f);   // +X
        quad(vc, m, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, 0.80f);   // -X
        quad(vc, m, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, 0.92f);   // +Z
        quad(vc, m, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, r, g, b, 0.66f);   // -Z
    }

    /** quad plein, émis dans les deux sens (aucun souci de culling). */
    private static void quad(VertexConsumer vc, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float r, float g, float b, float shade) {
        float rr = r * shade, gg = g * shade, bb = b * shade;
        vc.vertex(m, ax, ay, az).color(rr, gg, bb, 1f);
        vc.vertex(m, bx, by, bz).color(rr, gg, bb, 1f);
        vc.vertex(m, cx, cy, cz).color(rr, gg, bb, 1f);
        vc.vertex(m, dx, dy, dz).color(rr, gg, bb, 1f);
        vc.vertex(m, dx, dy, dz).color(rr, gg, bb, 1f);
        vc.vertex(m, cx, cy, cz).color(rr, gg, bb, 1f);
        vc.vertex(m, bx, by, bz).color(rr, gg, bb, 1f);
        vc.vertex(m, ax, ay, az).color(rr, gg, bb, 1f);
    }

    @Override
    public Identifier getTexture(SeagullEntity entity) { return TEX; }
}
