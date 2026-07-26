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
 * Ondes de choc du boss : anneau d'énergie qui déferle au sol (lèvre verticale
 * + traîne), flash central, poussière soulevée. Esquive = sauter.
 */
public final class WaveFx {

    private record Wave(Vec3d pos, long startNanos, int color) {}

    private static final List<Wave> WAVES = new ArrayList<>();
    private static final int[] COLORS = {0x37E6C8, 0x37E6C8, 0xB44CFF, 0xFF5A3C};
    private static final double LIFE = 1.15;    // secondes (22 ticks serveur)
    private static final double MAX_R = 9.0;

    /** dernier slam (pour l'anim d'écrasement du Capitaine dans son renderer). */
    public static long lastSlamNanos = 0;

    private WaveFx() {}

    public static void add(double x, double y, double z, int difficulty) {
        WAVES.add(new Wave(new Vec3d(x, y, z), System.nanoTime(),
                COLORS[MathHelper.clamp(difficulty, 1, 3)]));
        lastSlamNanos = System.nanoTime();
    }

    public static void render(WorldRenderContext context) {
        if (WAVES.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        for (Iterator<Wave> it = WAVES.iterator(); it.hasNext(); ) {
            Wave w = it.next();
            double age = (System.nanoTime() - w.startNanos) / 1e9;
            if (age > LIFE) { it.remove(); continue; }
            float p = (float) (age / LIFE);
            double r = 0.4 + p * MAX_R;
            float alpha = (1f - p) * 0.9f;
            float cr = ((w.color >> 16) & 0xFF) / 255f;
            float cg = ((w.color >> 8) & 0xFF) / 255f;
            float cb = (w.color & 0xFF) / 255f;
            Vec3d c = w.pos.add(0, 0.06, 0);

            int n = 40;
            double thick = 0.65;         // traîne intérieure
            double lip = 0.75 * (1 - p); // lèvre verticale qui s'affaisse
            for (int i = 0; i < n; i++) {
                double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
                Vec3d o0 = new Vec3d(Math.cos(a0), 0, Math.sin(a0));
                Vec3d o1 = new Vec3d(Math.cos(a1), 0, Math.sin(a1));
                // sol : anneau blanc-chaud → couleur
                quad(vc, mat, c.add(o0.multiply(r - thick)), c.add(o1.multiply(r - thick)),
                        c.add(o1.multiply(r)), c.add(o0.multiply(r)),
                        cr, cg, cb, alpha * 0.25f, 1f, 1f, 1f, alpha);
                // lèvre verticale au front de l'onde
                quad(vc, mat, c.add(o0.multiply(r)), c.add(o1.multiply(r)),
                        c.add(o1.multiply(r)).add(0, lip, 0), c.add(o0.multiply(r)).add(0, lip, 0),
                        1f, 1f, 1f, alpha, cr, cg, cb, 0f);
            }
            // flash central au départ
            if (p < 0.22f) {
                float fa = (1f - p / 0.22f) * 0.8f;
                double fr = 1.2;
                quad(vc, mat, c.add(-fr, 0.02, -fr), c.add(fr, 0.02, -fr),
                        c.add(fr, 0.02, fr), c.add(-fr, 0.02, fr),
                        1f, 1f, 1f, fa, 1f, 1f, 1f, fa);
            }
            // poussière soulevée au front
            if (client.world.random.nextFloat() < 0.8f) {
                double a = client.world.random.nextDouble() * Math.PI * 2;
                client.world.addParticle(ParticleTypes.CLOUD,
                        w.pos.x + Math.cos(a) * r, w.pos.y + 0.15, w.pos.z + Math.sin(a) * r,
                        Math.cos(a) * 0.08, 0.06, Math.sin(a) * 0.08);
            }
        }
        matrices.pop();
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
