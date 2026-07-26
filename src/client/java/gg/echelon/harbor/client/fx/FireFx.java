package gg.echelon.harbor.client.fx;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * VRAIES zones de flammes : langues de feu billboardées qui dansent (cœur
 * jaune → orange → pointe rouge), halo orange pulsant au sol, braises.
 * Rendu additif = ça éclaire l'écran comme un vrai foyer.
 */
public final class FireFx {

    private record Zone(Vec3d pos, long startNanos, int durationTicks) {}

    private static final List<Zone> ZONES = new ArrayList<>();
    private static final double RADIUS = 3.5;

    private FireFx() {}

    public static void add(double x, double y, double z, int duration) {
        ZONES.add(new Zone(new Vec3d(x, y, z), System.nanoTime(), duration));
    }

    public static void render(WorldRenderContext context) {
        if (ZONES.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();
        double t = System.nanoTime() / 1e9;

        for (Iterator<Zone> it = ZONES.iterator(); it.hasNext(); ) {
            Zone z = it.next();
            double age = (t - z.startNanos / 1e9);
            double life = z.durationTicks / 20.0;
            if (age > life) { it.remove(); continue; }
            float env = (float) Math.min(1, Math.min(age / 0.4, (life - age) / 0.8));
            Vec3d c = z.pos;

            // ── SORT AU SOL : cercle net façon zone d'AoE
            float pulse = 0.85f + 0.15f * (float) Math.sin(t * 6 + c.x);
            double y = c.y + 0.06;

            // remplissage : dégradé doux centre → bord (respire)
            int n = 28;
            for (int i = 0; i < n; i++) {
                double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
                Vec3d q1 = new Vec3d(c.x + Math.cos(a0) * RADIUS, y, c.z + Math.sin(a0) * RADIUS);
                Vec3d q2 = new Vec3d(c.x + Math.cos(a1) * RADIUS, y, c.z + Math.sin(a1) * RADIUS);
                v(vc, mat, new Vec3d(c.x, y, c.z), 1f, 0.45f, 0.06f, 0.30f * env * pulse);
                v(vc, mat, q1, 1f, 0.30f, 0.02f, 0.10f * env);
                v(vc, mat, q2, 1f, 0.30f, 0.02f, 0.10f * env);
                v(vc, mat, new Vec3d(c.x, y, c.z), 1f, 0.45f, 0.06f, 0.30f * env * pulse);
            }

            // anneau extérieur épais orange + liseré blanc-chaud
            ring(vc, mat, c, y, RADIUS - 0.22, 0.22, 1f, 0.5f, 0.08f, 0.9f * env * pulse);
            ring(vc, mat, c, y + 0.005, RADIUS - 0.05, 0.05, 1f, 0.92f, 0.6f, 0.95f * env);

            // 2 anneaux de tirets contrarotatifs (les "runes" du sort)
            for (int ringI = 0; ringI < 2; ringI++) {
                double rr = ringI == 0 ? RADIUS * 0.62 : RADIUS * 0.38;
                double dir = ringI == 0 ? 1 : -1;
                int dashes = ringI == 0 ? 12 : 8;
                double spin = t * 1.4 * dir;
                for (int i = 0; i < dashes; i++) {
                    double a0 = Math.PI * 2 * i / dashes + spin;
                    double a1 = a0 + 0.24;
                    Vec3d q1 = new Vec3d(c.x + Math.cos(a0) * rr, y + 0.004, c.z + Math.sin(a0) * rr);
                    Vec3d q2 = new Vec3d(c.x + Math.cos(a1) * rr, y + 0.004, c.z + Math.sin(a1) * rr);
                    Vec3d q3 = new Vec3d(c.x + Math.cos(a1) * (rr + 0.14), y + 0.004, c.z + Math.sin(a1) * (rr + 0.14));
                    Vec3d q4 = new Vec3d(c.x + Math.cos(a0) * (rr + 0.14), y + 0.004, c.z + Math.sin(a0) * (rr + 0.14));
                    quad(vc, mat, q1, q2, q3, q4, 1f, 0.75f, 0.25f, 0.8f * env, 1f, 0.55f, 0.1f, 0.5f * env);
                }
            }

            // rebord lumineux : petit mur de lumière au bord qui s'évanouit en montant
            int m2 = 30;
            for (int i = 0; i < m2; i++) {
                double a0 = Math.PI * 2 * i / m2, a1 = Math.PI * 2 * (i + 1) / m2;
                double wob = 0.30 + 0.08 * Math.sin(t * 5 + i * 1.3);
                Vec3d b1 = new Vec3d(c.x + Math.cos(a0) * RADIUS, y, c.z + Math.sin(a0) * RADIUS);
                Vec3d b2 = new Vec3d(c.x + Math.cos(a1) * RADIUS, y, c.z + Math.sin(a1) * RADIUS);
                quad(vc, mat, b1, b2, b2.add(0, wob, 0), b1.add(0, wob, 0),
                        1f, 0.55f, 0.1f, 0.55f * env * pulse, 1f, 0.3f, 0.02f, 0f);
            }

            // braises + fumée
            if (client.world.random.nextFloat() < 0.5f * env) {
                double a = client.world.random.nextDouble() * Math.PI * 2;
                double r = client.world.random.nextDouble() * RADIUS;
                client.world.addParticle(ParticleTypes.LAVA,
                        c.x + Math.cos(a) * r, c.y + 0.2, c.z + Math.sin(a) * r, 0, 0.05, 0);
            }
            if (client.world.random.nextFloat() < 0.7f * env) {
                double a = client.world.random.nextDouble() * Math.PI * 2;
                double r = client.world.random.nextDouble() * RADIUS * 0.8;
                client.world.addParticle(ParticleTypes.LARGE_SMOKE,
                        c.x + Math.cos(a) * r, c.y + 1.0, c.z + Math.sin(a) * r, 0, 0.08, 0);
            }
        }
        matrices.pop();
    }

    /** anneau plat au sol. */
    private static void ring(VertexConsumer vc, Matrix4f mat, Vec3d c, double y, double rad, double w,
                             float r, float g, float b, float a) {
        int n = 30;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            Vec3d q1 = new Vec3d(c.x + Math.cos(a0) * rad, y, c.z + Math.sin(a0) * rad);
            Vec3d q2 = new Vec3d(c.x + Math.cos(a1) * rad, y, c.z + Math.sin(a1) * rad);
            Vec3d q3 = new Vec3d(c.x + Math.cos(a1) * (rad + w), y, c.z + Math.sin(a1) * (rad + w));
            Vec3d q4 = new Vec3d(c.x + Math.cos(a0) * (rad + w), y, c.z + Math.sin(a0) * (rad + w));
            quad(vc, mat, q1, q2, q3, q4, r, g, b, a, r, g, b, a);
        }
    }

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
}
