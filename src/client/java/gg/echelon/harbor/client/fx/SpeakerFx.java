package gg.echelon.harbor.client.fx;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Util;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * CONTOUR DU PARLEUR : quand quelqu'un te parle en canal 📍 PROCHE (ou te
 * mentionne à portée), un halo lumineux monte le long de son modèle et deux
 * anneaux au sol s'estompent en douceur. On identifie tout de suite qui parle.
 * <p>Rendu additif world-space, un seul VertexConsumer à la fois, zéro
 * allocation par frame (aucune liste construite pendant le rendu).
 */
public final class SpeakerFx {

    private static final long LIFE = 4200;                 // durée du halo (ms)
    private static final Map<UUID, Long> SPEAKING = new ConcurrentHashMap<>();

    private SpeakerFx() {}

    /** un joueur vient de parler à proximité (payload serveur). */
    public static void speak(UUID id) {
        SPEAKING.put(id, Util.getMeasuringTimeMs());
    }

    public static void render(WorldRenderContext context) {
        if (SPEAKING.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        long now = Util.getMeasuringTimeMs();
        SPEAKING.entrySet().removeIf(e -> now - e.getValue() > LIFE);
        if (SPEAKING.isEmpty()) return;

        float tickDelta = context.tickCounter().getTickDelta(false);
        var cp = context.camera().getPos();
        MatrixStack ms = context.matrixStack();

        for (AbstractClientPlayerEntity pl : mc.world.getPlayers()) {
            Long start = SPEAKING.get(pl.getUuid());
            if (start == null || pl == mc.player) continue;
            if (pl.squaredDistanceTo(cp.x, cp.y, cp.z) > 72 * 72) continue;

            long age = now - start;
            float k = age / (float) LIFE;                   // 0 → 1
            if (k < 0 || k > 1) continue;
            // fondu doux : plein au début, extinction en douceur (courbe cubique)
            float fade = (1f - k) * (1f - k) * (1f - k);
            // léger battement pour que ça respire
            float pulse = 0.85f + 0.15f * (float) Math.sin(age * 0.006);
            float alpha = fade * pulse;
            if (alpha < 0.01f) continue;

            var p = pl.getLerpedPos(tickDelta);
            ms.push();
            ms.translate(p.x - cp.x, p.y - cp.y + 0.02, p.z - cp.z);
            Matrix4f m = ms.peek().getPositionMatrix();
            VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
            // deux anneaux au sol : un serré fixe, un qui s'ouvre en fondant
            ring(vc, m, 0.62f, 0.14f, alpha * 0.85f);
            ring(vc, m, 0.62f + k * 0.85f, 0.10f + k * 0.30f, alpha * 0.45f);
            // colonne lumineuse : la silhouette est cernée d'un voile vertical
            column(vc, m, 0.60f, pl.getHeight() + 0.25f, alpha * 0.30f);
            ms.pop();
        }
    }

    /** anneau horizontal or/vert additif (plan XZ, y = 0). */
    private static void ring(VertexConsumer vc, Matrix4f m, float r, float th, float a) {
        if (a <= 0.004f) return;
        final int seg = 40;
        final float cr = 0.98f, cg = 0.86f, cb = 0.36f;   // or Harbor 0xFFD060
        for (int i = 0; i < seg; i++) {
            double a0 = (Math.PI * 2 * i) / seg, a1 = (Math.PI * 2 * (i + 1)) / seg;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            vc.vertex(m, c0 * r, 0, s0 * r).color(cr, cg, cb, a);
            vc.vertex(m, c0 * (r + th), 0, s0 * (r + th)).color(cr, cg, cb, a * 0.15f);
            vc.vertex(m, c1 * (r + th), 0, s1 * (r + th)).color(cr, cg, cb, a * 0.15f);
            vc.vertex(m, c1 * r, 0, s1 * r).color(cr, cg, cb, a);
        }
    }

    /** voile vertical autour du joueur : dégradé du sol vers le haut. */
    private static void column(VertexConsumer vc, Matrix4f m, float r, float h, float a) {
        if (a <= 0.004f) return;
        final int seg = 20;
        final float cr = 0.98f, cg = 0.86f, cb = 0.36f;
        for (int i = 0; i < seg; i++) {
            double a0 = (Math.PI * 2 * i) / seg, a1 = (Math.PI * 2 * (i + 1)) / seg;
            float x0 = (float) Math.cos(a0) * r, z0 = (float) Math.sin(a0) * r;
            float x1 = (float) Math.cos(a1) * r, z1 = (float) Math.sin(a1) * r;
            vc.vertex(m, x0, 0, z0).color(cr, cg, cb, a);
            vc.vertex(m, x0, h, z0).color(cr, cg, cb, 0f);
            vc.vertex(m, x1, h, z1).color(cr, cg, cb, 0f);
            vc.vertex(m, x1, 0, z1).color(cr, cg, cb, a);
        }
    }
}
