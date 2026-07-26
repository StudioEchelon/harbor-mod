package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.GunFeel;
import gg.echelon.harbor.item.PirateGunItem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Feel client du tir : flash de bouche (~2 frames, quad additif billboard),
 * tracers (fenêtre lumineuse qui parcourt le rayon et s'estompe, pattern
 * quads WaveFx), impacts (particules crit + petit décal fondu sur la face).
 * Prédiction client du rayon — les dégâts restent le raycast serveur.
 */
public final class GunFx {

    private record Tracer(Vec3d from, Vec3d to, long startNanos) {}
    private record Decal(Vec3d pos, Direction face, long startNanos) {}

    private static final List<Tracer> TRACERS = new ArrayList<>();
    private static final List<Decal> DECALS = new ArrayList<>();
    private static long flashNanos = -1;
    private static Vec3d flashPos = null;

    private static final double TRACER_LIFE = 0.16;   // s
    private static final double DECAL_LIFE = 4.0;     // s
    private static final double FLASH_LIFE = 0.055;   // s ≈ 2 frames

    private GunFx() {}

    /** au départ du tir : flash + un tracer par plomb + impacts (raycast client). */
    public static void shot(PirateGunItem gun) {
        var mc = MinecraftClient.getInstance();
        var p = mc.player;
        if (p == null || mc.world == null) return;

        Vec3d eye = p.getEyePos();
        Vec3d look = p.getRotationVec(1f);
        Vec3d right = look.crossProduct(new Vec3d(0, 1, 0)).normalize();
        // bouche du canon : devant, un peu à droite/bas — recentrée en ADS
        float e = GunFeel.adsEased();
        Vec3d muzzle = eye.add(look.multiply(0.95))
                .add(right.multiply(0.14 * (1 - e)))
                .add(0, -0.12 + 0.04 * e, 0);
        flashPos = muzzle;
        flashNanos = System.nanoTime();

        float spread = gun.spreadDeg() * (GunFeel.ads > 0.5f ? 0.45f : 1f);
        for (int i = 0; i < gun.pellets(); i++) {
            Vec3d dir = look;
            if (spread > 0) {
                double s = Math.toRadians(spread);
                dir = look.add((mc.world.random.nextDouble() - 0.5) * s * 2,
                        (mc.world.random.nextDouble() - 0.5) * s * 2,
                        (mc.world.random.nextDouble() - 0.5) * s * 2).normalize();
            }
            double dist = gun.range();
            var hit = mc.world.raycast(new RaycastContext(eye, eye.add(dir.multiply(dist)),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, p));
            if (hit.getType() != HitResult.Type.MISS) {
                dist = eye.distanceTo(hit.getPos());
                if (hit instanceof BlockHitResult bhr) {
                    DECALS.add(new Decal(hit.getPos(), bhr.getSide(), System.nanoTime()));
                    Vec3d n = Vec3d.of(bhr.getSide().getVector());
                    for (int k = 0; k < 3; k++) {
                        mc.world.addParticle(ParticleTypes.CRIT,
                                hit.getPos().x, hit.getPos().y, hit.getPos().z,
                                n.x * 0.08 + (mc.world.random.nextDouble() - 0.5) * 0.06,
                                n.y * 0.08 + 0.03,
                                n.z * 0.08 + (mc.world.random.nextDouble() - 0.5) * 0.06);
                    }
                    mc.world.addParticle(ParticleTypes.SMOKE,
                            hit.getPos().x, hit.getPos().y, hit.getPos().z,
                            n.x * 0.02, 0.02, n.z * 0.02);
                }
            }
            TRACERS.add(new Tracer(muzzle, eye.add(dir.multiply(dist)), System.nanoTime()));
        }
    }

    public static void render(WorldRenderContext context) {
        if (TRACERS.isEmpty() && DECALS.isEmpty() && flashNanos < 0) return;
        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = matrices.peek().getPositionMatrix();
        long now = System.nanoTime();

        // ── décals d'impact : quad sombre translucide plaqué sur la face
        if (!DECALS.isEmpty()) {
            VertexConsumer dq = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            for (Iterator<Decal> it = DECALS.iterator(); it.hasNext(); ) {
                Decal d = it.next();
                double age = (now - d.startNanos) / 1e9;
                if (age > DECAL_LIFE) { it.remove(); continue; }
                float a = (float) (0.55 * (1 - age / DECAL_LIFE));
                drawDecal(dq, mat, d, a);
            }
        }

        // ── tracers + flash : couche additive (lightning)
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        for (Iterator<Tracer> it = TRACERS.iterator(); it.hasNext(); ) {
            Tracer t = it.next();
            double age = (now - t.startNanos) / 1e9;
            if (age > TRACER_LIFE) { it.remove(); continue; }
            drawTracer(vc, mat, cam, t, (float) (age / TRACER_LIFE));
        }
        if (flashNanos > 0) {
            double age = (now - flashNanos) / 1e9;
            if (age > FLASH_LIFE || flashPos == null) flashNanos = -1;
            else drawFlash(vc, mat, context, age);
        }
        matrices.pop();
    }

    /** fenêtre lumineuse qui glisse le long du rayon, queue transparente. */
    private static void drawTracer(VertexConsumer vc, Matrix4f mat, Vec3d cam, Tracer t, float p) {
        Vec3d full = t.to.subtract(t.from);
        double len = full.length();
        if (len < 0.05) return;
        Vec3d dir = full.multiply(1.0 / len);
        double window = Math.min(len, 5.0);
        double head = p * (len + window);
        double a0 = MathHelper.clamp(head - window, 0, len);
        double a1 = MathHelper.clamp(head, 0, len);
        if (a1 - a0 < 0.02) return;
        Vec3d s = t.from.add(dir.multiply(a0));
        Vec3d e = t.from.add(dir.multiply(a1));
        Vec3d mid = t.from.add(dir.multiply((a0 + a1) * 0.5));
        Vec3d side = dir.crossProduct(cam.subtract(mid));
        if (side.lengthSquared() < 1e-6) return;
        side = side.normalize().multiply(0.030);
        float alpha = (1f - p) * 0.85f;
        // queue (transparente) → tête (chaude et brillante)
        quad(vc, mat, s.subtract(side), s.add(side), e.add(side), e.subtract(side),
                1f, 0.82f, 0.5f, alpha * 0.15f, 1f, 0.9f, 0.65f, alpha);
    }

    /** étoile billboard additive à la bouche du canon. */
    private static void drawFlash(VertexConsumer vc, Matrix4f mat, WorldRenderContext context, double age) {
        float k = (float) (1 - age / FLASH_LIFE);
        float h = 0.16f + 0.14f * k;
        var rot = context.camera().getRotation();
        Vec3d up = v3(new Vector3f(0, 1, 0).rotate(rot));
        Vec3d left = v3(new Vector3f(1, 0, 0).rotate(rot));
        Vec3d c = flashPos;
        float a = 0.85f * k;
        // quad face caméra + quad tourné à 45° (étoile)
        Vec3d u1 = up.multiply(h), l1 = left.multiply(h);
        Vec3d u2 = up.add(left).normalize().multiply(h * 0.8);
        Vec3d l2 = up.subtract(left).normalize().multiply(h * 0.8);
        quad(vc, mat, c.subtract(l1).subtract(u1), c.add(l1).subtract(u1),
                c.add(l1).add(u1), c.subtract(l1).add(u1),
                1f, 0.85f, 0.45f, a, 1f, 0.95f, 0.7f, a);
        quad(vc, mat, c.subtract(l2).subtract(u2), c.add(l2).subtract(u2),
                c.add(l2).add(u2), c.subtract(l2).add(u2),
                1f, 0.8f, 0.4f, a * 0.7f, 1f, 0.9f, 0.6f, a * 0.7f);
    }

    private static void drawDecal(VertexConsumer vc, Matrix4f mat, Decal d, float alpha) {
        Vec3d n = Vec3d.of(d.face.getVector());
        Vec3d t1, t2;
        switch (d.face.getAxis()) {
            case X -> { t1 = new Vec3d(0, 1, 0); t2 = new Vec3d(0, 0, 1); }
            case Y -> { t1 = new Vec3d(1, 0, 0); t2 = new Vec3d(0, 0, 1); }
            default -> { t1 = new Vec3d(1, 0, 0); t2 = new Vec3d(0, 1, 0); }
        }
        double s = 0.09;
        Vec3d c = d.pos.add(n.multiply(0.008));
        Vec3d p1 = c.subtract(t1.multiply(s)).subtract(t2.multiply(s));
        Vec3d p2 = c.add(t1.multiply(s)).subtract(t2.multiply(s));
        Vec3d p3 = c.add(t1.multiply(s)).add(t2.multiply(s));
        Vec3d p4 = c.subtract(t1.multiply(s)).add(t2.multiply(s));
        quad(vc, mat, p1, p2, p3, p4, 0.07f, 0.06f, 0.05f, alpha, 0.07f, 0.06f, 0.05f, alpha);
    }

    /** quad double face, dégradé bord 1→2 (même pattern que WaveFx). */
    private static void quad(VertexConsumer vc, Matrix4f mat, Vec3d p1, Vec3d p2, Vec3d p3, Vec3d p4,
                             float r1, float g1, float b1, float a1,
                             float r2, float g2, float b2, float a2) {
        v(vc, mat, p1, r1, g1, b1, a1); v(vc, mat, p2, r1, g1, b1, a1);
        v(vc, mat, p3, r2, g2, b2, a2); v(vc, mat, p4, r2, g2, b2, a2);
        v(vc, mat, p4, r2, g2, b2, a2); v(vc, mat, p3, r2, g2, b2, a2);
        v(vc, mat, p2, r1, g1, b1, a1); v(vc, mat, p1, r1, g1, b1, a1);
    }

    private static void v(VertexConsumer vc, Matrix4f mat, Vec3d p, float r, float g, float b, float a) {
        vc.vertex(mat, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
    }

    private static Vec3d v3(Vector3f v) { return new Vec3d(v.x, v.y, v.z); }
}
