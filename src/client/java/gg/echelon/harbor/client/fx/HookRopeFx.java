package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.entity.HookProjectileEntity;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * CORDE du crochet de raft : segments de corde couleur chanvre entre la main
 * du lanceur et chaque {@link HookProjectileEntity} du monde client. Léger
 * affaissement caténaire en vol / planté, corde TENDUE en phase retour.
 * Quads fins face caméra, aucune allocation lourde par frame.
 */
public final class HookRopeFx {

    private static final int SEGMENTS = 14;
    private static final float HALF_W = 0.03f;   // demi-épaisseur des quads
    // couleur chanvre (haut de segment) — légèrement plus sombre vers le bas
    private static final float R = 0.62f, G = 0.50f, B = 0.34f, A = 0.95f;

    private HookRopeFx() {}

    public static void render(WorldRenderContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();

        boolean any = false;
        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof HookProjectileEntity hook)) continue;
            Entity owner = hook.getOwner();
            if (owner == null) continue;

            if (!any) {
                matrices.push();
                matrices.translate(-cam.x, -cam.y, -cam.z);
                any = true;
            }

            // point d'attache : approx épaule/main du lanceur (décalé à droite du regard)
            Vec3d look = owner.getRotationVec(tickDelta);
            Vec3d side = new Vec3d(-look.z, 0, look.x).normalize();   // latéral droit
            Vec3d hand = owner.getCameraPosVec(tickDelta).add(side.multiply(0.3)).add(0, -0.25, 0);
            Vec3d tip = hook.getLerpedPos(tickDelta).add(0, hook.getHeight() * 0.5, 0);

            double dist = hand.distanceTo(tip);
            // affaissement caténaire léger ; corde TENDUE au retour, quasi tendue
            // pendant la traction d'une prise (elle raccourcit à vue d'œil)
            boolean pulling = hook.isPulling();
            double sag = hook.isReturning() ? 0 : pulling ? dist * 0.015 : dist * 0.06;

            // vibration subtile de corde sous tension pendant la traction
            Vec3d perp = Vec3d.ZERO;
            double vibTime = 0;
            if (pulling && dist > 1e-3) {
                Vec3d dir = tip.subtract(hand).multiply(1 / dist);
                perp = Math.abs(dir.y) > 0.98
                        ? new Vec3d(1, 0, 0)
                        : dir.crossProduct(new Vec3d(0, 1, 0)).normalize();
                vibTime = client.world.getTime() + tickDelta;
            }

            VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            Matrix4f mat = matrices.peek().getPositionMatrix();

            Vec3d prev = hand;
            for (int i = 1; i <= SEGMENTS; i++) {
                double t = (double) i / SEGMENTS;
                // parabole ~caténaire : max d'affaissement au milieu, nul aux extrémités
                double drop = sag * 4 * t * (1 - t);
                Vec3d p = hand.lerp(tip, t).add(0, -drop, 0);
                if (pulling) {
                    // onde stationnaire discrète : nulle aux extrémités, max au milieu
                    double vib = Math.sin(vibTime * 1.9 + i * 1.35) * 0.035 * 4 * t * (1 - t);
                    p = p.add(perp.multiply(vib));
                }
                segment(vc, mat, prev, p, cam);
                prev = p;
            }
        }
        if (any) matrices.pop();
    }

    /** un segment de corde : deux quads croisés fins orientés face caméra. */
    private static void segment(VertexConsumer vc, Matrix4f mat, Vec3d a, Vec3d b, Vec3d cam) {
        Vec3d dir = b.subtract(a);
        double len = dir.length();
        if (len < 1e-4) return;
        dir = dir.multiply(1 / len);

        // épaisseur face caméra
        Vec3d toCam = cam.subtract(a.add(b).multiply(0.5)).normalize();
        Vec3d w1 = dir.crossProduct(toCam).normalize().multiply(HALF_W);
        // deuxième plan croisé pour rester visible sous tous les angles
        Vec3d w2 = dir.crossProduct(w1).normalize().multiply(HALF_W);

        quad(vc, mat, a, b, w1);
        quad(vc, mat, a, b, w2);
    }

    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3d a, Vec3d b, Vec3d w) {
        // bord bas (a+w côté sombre) → nuance plus sombre vers le bas du quad
        float dr = R * 0.78f, dg = G * 0.78f, db = B * 0.78f;
        vc.vertex(mat, (float) (a.x - w.x), (float) (a.y - w.y), (float) (a.z - w.z)).color(dr, dg, db, A);
        vc.vertex(mat, (float) (a.x + w.x), (float) (a.y + w.y), (float) (a.z + w.z)).color(R, G, B, A);
        vc.vertex(mat, (float) (b.x + w.x), (float) (b.y + w.y), (float) (b.z + w.z)).color(R, G, B, A);
        vc.vertex(mat, (float) (b.x - w.x), (float) (b.y - w.y), (float) (b.z - w.z)).color(dr, dg, db, A);
    }
}
