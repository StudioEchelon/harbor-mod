package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.Voice;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Util;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * BULLE DE VOIX au-dessus des joueurs qui parlent : petite bulle de BD sombre
 * avec queue, lignes de micro qui dansent selon le volume réel. Pop élastique
 * à l'apparition, rétrécit à la disparition. Billboard face caméra.
 */
public final class VoiceBubbleFx {

    private static final Map<UUID, Long> APPEAR = new HashMap<>();
    private static final float[] PROFILE = {0.55f, 0.8f, 1f, 0.8f, 0.55f};   // silhouette des 5 barres

    private VoiceBubbleFx() {}

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        long now = Util.getMeasuringTimeMs();
        float tickDelta = context.tickCounter().getTickDelta(false);
        Vec3d cam = context.camera().getPos();
        MatrixStack ms = context.matrixStack();

        for (AbstractClientPlayerEntity pl : mc.world.getPlayers()) {
            boolean self = pl == mc.player;
            if (self && mc.options.getPerspective().isFirstPerson()) continue;

            float level;
            long sinceLast;
            if (self) {
                if (!Voice.isTalking()) { APPEAR.remove(pl.getUuid()); continue; }
                level = Voice.selfLevel;
                sinceLast = 0;
            } else {
                Long last = Voice.ACTIVE.get(pl.getUuid());
                if (last == null || now - last > 350) { APPEAR.remove(pl.getUuid()); continue; }
                level = Voice.LEVEL.getOrDefault(pl.getUuid(), 0f);
                sinceLast = now - last;
            }

            long appeared = APPEAR.computeIfAbsent(pl.getUuid(), id -> now);

            // pop élastique à l'entrée, rétrécissement en sortie
            float in = Math.min(1f, (now - appeared) / 180f);
            float c3 = 1.70158f;
            float pop = 1 + (c3 + 1) * (float) Math.pow(in - 1, 3) + c3 * (float) Math.pow(in - 1, 2);
            float out = sinceLast > 250 ? Math.max(0f, (350 - sinceLast) / 100f) : 1f;
            float scale = 0.02f * pop * out;
            if (scale <= 0.001f) continue;

            Vec3d p = pl.getLerpedPos(tickDelta)
                    .add(0, pl.getHeight() + 0.95 + Math.sin(now * 0.003 + pl.getId()) * 0.03, 0);

            ms.push();
            ms.translate(p.x - cam.x, p.y - cam.y, p.z - cam.z);
            ms.multiply(context.camera().getRotation());
            ms.scale(-scale, -scale, scale);          // convention nametag : +y vers le bas
            Matrix4f m = ms.peek().getPositionMatrix();

            float hw = 15f, hh = 8f;                  // demi-taille de la bulle (unités "px")
            // corps sombre + queue vers le joueur (bas) — TOUT le solide d'abord :
            // demander un 2e layer au provider clôt le buffer précédent ("Not building!")
            VertexConsumer solid = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            quad(solid, m, -hw, -hh, hw, hh, 0.045f, 0.09f, 0.06f, 1f);
            tri(solid, m, -3.2f, hh, 3.2f, hh, 0f, hh + 4.5f, 0.045f, 0.09f, 0.06f, 1f);

            VertexConsumer glow = context.consumers().getBuffer(RenderLayer.getLightning());

            // liseré vert lumineux (pulse avec le volume)
            float g = 0.35f + Math.min(0.65f, level * 1.6f);
            quad(glow, m, -hw, -hh, hw, -hh + 0.9f, 0.14f * g, 0.6f * g, 0.32f * g, 0.9f);
            quad(glow, m, -hw, hh - 0.9f, hw, hh, 0.10f * g, 0.45f * g, 0.24f * g, 0.9f);
            quad(glow, m, -hw, -hh, -hw + 0.9f, hh, 0.12f * g, 0.5f * g, 0.28f * g, 0.9f);
            quad(glow, m, hw - 0.9f, -hh, hw, hh, 0.12f * g, 0.5f * g, 0.28f * g, 0.9f);

            // 5 lignes de micro qui dansent (centrées verticalement)
            for (int i = 0; i < 5; i++) {
                float wob = 0.75f + 0.25f * (float) Math.sin(now * 0.021 + i * 1.9 + pl.getId());
                float h = (1.6f + level * 9.5f * PROFILE[i] * wob) * 0.5f;
                float bx = -8f + i * 4f;
                quad(glow, m, bx - 0.8f, -h, bx + 0.8f, h,
                        0.35f + 0.4f * level, 0.95f, 0.55f, 1f);
            }
            ms.pop();
        }
    }

    private static void quad(VertexConsumer vc, Matrix4f m, float x1, float y1, float x2, float y2,
                             float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, 0).color(r, g, b, a);
        vc.vertex(m, x1, y2, 0).color(r, g, b, a);
        vc.vertex(m, x2, y2, 0).color(r, g, b, a);
        vc.vertex(m, x2, y1, 0).color(r, g, b, a);
        // dos (face opposée) pour rester visible sous tous les angles
        vc.vertex(m, x2, y1, 0).color(r, g, b, a);
        vc.vertex(m, x2, y2, 0).color(r, g, b, a);
        vc.vertex(m, x1, y2, 0).color(r, g, b, a);
        vc.vertex(m, x1, y1, 0).color(r, g, b, a);
    }

    private static void tri(VertexConsumer vc, Matrix4f m, float x1, float y1, float x2, float y2,
                            float x3, float y3, float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, 0).color(r, g, b, a);
        vc.vertex(m, x2, y2, 0).color(r, g, b, a);
        vc.vertex(m, x3, y3, 0).color(r, g, b, a);
        vc.vertex(m, x3, y3, 0).color(r, g, b, a);
        vc.vertex(m, x3, y3, 0).color(r, g, b, a);
        vc.vertex(m, x2, y2, 0).color(r, g, b, a);
        vc.vertex(m, x1, y1, 0).color(r, g, b, a);
        vc.vertex(m, x1, y1, 0).color(r, g, b, a);
    }
}
