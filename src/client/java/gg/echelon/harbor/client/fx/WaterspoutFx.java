package gg.echelon.harbor.client.fx;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.world.Heightmap;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * TROMBE MARINE — entonnoir d'eau tourbillonnant 100 % dessiné (aucune
 * particule vanilla) : colonne de bandes en spirale qui rétrécit vers la mer,
 * ondulation du fût, écume à la base, débris qui orbitent en montant.
 * Position dérivée déterministe (même formule que le serveur).
 */
public final class WaterspoutFx {

    private static final double SPEED = 2.0;   // blocs/s (= 0.10/tick serveur)
    private static final int LEVELS = 15;
    private static final int SEGS = 10;
    private static final float HEIGHT = 34f;

    private WaterspoutFx() {}

    public static void render(WorldRenderContext context) {
        if (OceanRenderer.EVENTS.isEmpty()) return;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        double now = System.nanoTime() / 1e9;

        for (OceanRenderer.SeaEvent e : OceanRenderer.EVENTS) {
            if (e.type() != 2) continue;
            double age = now - e.startNanos() / 1e9;
            double life = e.durationTicks() / 20.0;
            if (age > life) continue;
            float env = (float) Math.min(1, Math.min(age / 4.0, (life - age) / 4.0));
            if (env <= 0) continue;

            double sx = e.x() + e.dirX() * age * SPEED;
            double sz = e.z() + e.dirZ() * age * SPEED;
            if (Math.hypot(sx - cam.x, sz - cam.z) > 260) continue;
            int top = client.world.getTopY(Heightmap.Type.MOTION_BLOCKING, (int) sx, (int) sz);
            double sea = top - 0.1;

            matrices.push();
            matrices.translate(-cam.x, -cam.y, -cam.z);
            VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            Matrix4f mat = matrices.peek().getPositionMatrix();

            double t = now * 4.6;                       // vitesse de rotation
            // fût : bandes hélicoïdales entre niveaux successifs
            for (int lv = 0; lv < LEVELS; lv++) {
                float f0 = lv / (float) LEVELS, f1 = (lv + 1) / (float) LEVELS;
                double y0 = sea + f0 * HEIGHT, y1 = sea + f1 * HEIGHT;
                // rayon : étroit à la mer, évasé en haut + respiration
                double r0 = (1.1 + Math.pow(f0, 1.6) * 6.2) * (0.92 + 0.08 * Math.sin(t * 0.7 + f0 * 5));
                double r1 = (1.1 + Math.pow(f1, 1.6) * 6.2) * (0.92 + 0.08 * Math.sin(t * 0.7 + f1 * 5));
                // le fût SERPENTE (offset du centre par niveau)
                double ox0 = Math.sin(t * 0.5 + f0 * 4.2) * f0 * 2.4, oz0 = Math.cos(t * 0.42 + f0 * 3.6) * f0 * 2.4;
                double ox1 = Math.sin(t * 0.5 + f1 * 4.2) * f1 * 2.4, oz1 = Math.cos(t * 0.42 + f1 * 3.6) * f1 * 2.4;
                float aa = (0.34f - f0 * 0.16f) * env;   // plus dense en bas
                for (int i = 0; i < SEGS; i++) {
                    double a0 = Math.PI * 2 * i / SEGS + t + f0 * 2.8;       // spirale
                    double a1 = Math.PI * 2 * (i + 0.72) / SEGS + t + f0 * 2.8;
                    double b0 = Math.PI * 2 * i / SEGS + t + f1 * 2.8;
                    double b1 = Math.PI * 2 * (i + 0.72) / SEGS + t + f1 * 2.8;
                    float g = 0.62f + 0.10f * (i % 2);   // gris-bleu strié
                    vc.vertex(mat, (float) (sx + ox0 + Math.cos(a0) * r0), (float) y0, (float) (sz + oz0 + Math.sin(a0) * r0)).color(g * 0.75f, g * 0.86f, g, aa);
                    vc.vertex(mat, (float) (sx + ox0 + Math.cos(a1) * r0), (float) y0, (float) (sz + oz0 + Math.sin(a1) * r0)).color(g * 0.75f, g * 0.86f, g, aa);
                    vc.vertex(mat, (float) (sx + ox1 + Math.cos(b1) * r1), (float) y1, (float) (sz + oz1 + Math.sin(b1) * r1)).color(g * 0.75f, g * 0.86f, g, aa * 0.8f);
                    vc.vertex(mat, (float) (sx + ox1 + Math.cos(b0) * r1), (float) y1, (float) (sz + oz1 + Math.sin(b0) * r1)).color(g * 0.75f, g * 0.86f, g, aa * 0.8f);
                }
            }

            // écume à la base : anneau blanc tournant + gerbes
            for (int i = 0; i < 14; i++) {
                double a0 = Math.PI * 2 * i / 14 + t * 1.6;
                double a1 = a0 + 0.32;
                double rr = 2.4 + 0.5 * Math.sin(t * 2 + i);
                float fa = 0.5f * env;
                vc.vertex(mat, (float) (sx + Math.cos(a0) * rr), (float) (sea + 0.15), (float) (sz + Math.sin(a0) * rr)).color(0.96f, 1f, 1f, fa);
                vc.vertex(mat, (float) (sx + Math.cos(a1) * rr), (float) (sea + 0.15), (float) (sz + Math.sin(a1) * rr)).color(0.96f, 1f, 1f, fa);
                vc.vertex(mat, (float) (sx + Math.cos(a1) * (rr + 2.2)), (float) (sea + 0.05), (float) (sz + Math.sin(a1) * (rr + 2.2))).color(0.9f, 0.98f, 1f, 0f);
                vc.vertex(mat, (float) (sx + Math.cos(a0) * (rr + 2.2)), (float) (sea + 0.05), (float) (sz + Math.sin(a0) * (rr + 2.2))).color(0.9f, 0.98f, 1f, 0f);
            }

            // débris aspirés : petits éclats qui orbitent en montant
            for (int i = 0; i < 11; i++) {
                double ph = i * 2.39996;                          // angle d'or : répartition
                double up = ((now * (0.55 + (i % 4) * 0.12) + i * 0.37) % 1.0);
                double rr = 1.4 + Math.pow(up, 1.5) * 5.4;
                double an = ph + now * (5.4 - up * 2.2);
                double px = sx + Math.sin(now * 0.5 + up * 4.2) * up * 2.4 + Math.cos(an) * rr;
                double pz = sz + Math.cos(now * 0.42 + up * 3.6) * up * 2.4 + Math.sin(an) * rr;
                double py = sea + up * HEIGHT * 0.92;
                float sz2 = 0.10f + (i % 3) * 0.05f;
                float da = (float) ((1 - up * 0.7) * 0.7) * env;
                vc.vertex(mat, (float) (px - sz2), (float) py, (float) (pz - sz2)).color(0.78f, 0.86f, 0.9f, da);
                vc.vertex(mat, (float) (px + sz2), (float) py, (float) (pz - sz2)).color(0.78f, 0.86f, 0.9f, da);
                vc.vertex(mat, (float) (px + sz2), (float) (py + sz2 * 2), (float) (pz + sz2)).color(0.78f, 0.86f, 0.9f, da);
                vc.vertex(mat, (float) (px - sz2), (float) (py + sz2 * 2), (float) (pz + sz2)).color(0.78f, 0.86f, 0.9f, da);
            }
            matrices.pop();
        }
    }
}
