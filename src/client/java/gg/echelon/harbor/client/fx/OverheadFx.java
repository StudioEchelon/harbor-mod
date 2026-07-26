package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.client.Voice;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BULLES AU-DESSUS DES TÊTES : messages de chat (bulle sombre, police Zalando,
 * multi-lignes) + emotes façon Clash Royale (pop élastique, gros rebond).
 * S'empile proprement avec la bulle vocale : voix en bas, chat au milieu,
 * emote au sommet.
 */
public final class OverheadFx {

    public static final Identifier EMOTES_TEX = Identifier.of("harbor", "textures/gui/emotes.png");

    private record ChatB(String msg, long start, long life) {}
    private record EmoteB(int id, long start) {}

    private static final Map<UUID, ChatB> CHAT = new ConcurrentHashMap<>();
    private static final Map<UUID, EmoteB> EMOTE = new ConcurrentHashMap<>();
    private static final long EMOTE_LIFE = 2600;

    /** coéquipiers de clan (sync serveur) : contour + pseudo visible de loin. */
    public static volatile java.util.Set<UUID> CLAN_MATES = java.util.Set.of();

    private OverheadFx() {}

    public static void chat(UUID id, String msg) {
        long life = Math.min(7000, 2500 + msg.length() * 55L);
        CHAT.put(id, new ChatB(msg, Util.getMeasuringTimeMs(), life));
    }

    public static void emote(UUID id, int emoteId) {
        EMOTE.put(id, new EmoteB(emoteId, Util.getMeasuringTimeMs()));
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            mc.player.playSound(net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 0.5f, 1.9f);
        }
    }

    private static float popScale(long age, long life) {
        float in = Math.min(1f, age / 180f);
        float c3 = 1.70158f;
        float pop = 1 + (c3 + 1) * (float) Math.pow(in - 1, 3) + c3 * (float) Math.pow(in - 1, 2);
        long left = life - age;
        float out = left < 160 ? Math.max(0f, left / 160f) : 1f;
        return pop * out;
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        renderClanTags(context, mc);
        if (CHAT.isEmpty() && EMOTE.isEmpty()) return;
        long now = Util.getMeasuringTimeMs();
        float tickDelta = context.tickCounter().getTickDelta(false);
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;

        CHAT.entrySet().removeIf(e -> now - e.getValue().start > e.getValue().life);
        EMOTE.entrySet().removeIf(e -> now - e.getValue().start > EMOTE_LIFE);

        for (AbstractClientPlayerEntity pl : mc.world.getPlayers()) {
            UUID id = pl.getUuid();
            ChatB cb = CHAT.get(id);
            EmoteB eb = EMOTE.get(id);
            if (cb == null && eb == null) continue;
            if (pl == mc.player && mc.options.getPerspective().isFirstPerson()) continue;
            if (pl.squaredDistanceTo(cp.x, cp.y, cp.z) > 64 * 64) continue;

            // la bulle vocale occupe la base : on démarre au-dessus si elle est là
            boolean voice = (pl == mc.player && Voice.isTalking())
                    || (Voice.ACTIVE.containsKey(id) && now - Voice.ACTIVE.get(id) < 350);
            double baseY = pl.getHeight() + 0.95 + (voice ? 0.48 : 0);

            var p = pl.getLerpedPos(tickDelta);

            // ── bulle de chat ─────────────────────────────────────────
            if (cb != null) {
                long age = now - cb.start;
                float sc = 0.018f * popScale(age, cb.life);
                if (sc > 0.0008f) {
                    List<OrderedText> lines = tr.wrapLines(
                            Text.literal(cb.msg).setStyle(HarborUi.FONT), 110);
                    int bw = 0;
                    for (OrderedText l : lines) bw = Math.max(bw, tr.getWidth(l));
                    int bh = lines.size() * 10 + 6;

                    ms.push();
                    ms.translate(p.x - cp.x, p.y + baseY - cp.y, p.z - cp.z);
                    ms.multiply(cam.getRotation());
                    ms.scale(-sc, -sc, sc);
                    Matrix4f m = ms.peek().getPositionMatrix();

                    float hw = bw / 2f + 5;
                    // UNE case nette : fin liseré vert derrière (Z_BORDER), corps sombre
                    // opaque + queue par-dessus. Plus de bandes additives (getLightning)
                    // qui empilaient un halo vert flou au même z que la bulle.
                    VertexConsumer solid = context.consumers().getBuffer(RenderLayer.getDebugQuads());
                    BillboardText.rrect(solid, m, -hw - 1.1f, -bh - 1.1f, hw + 1.1f, 1.1f, 2.5f,
                            0.13f, 0.45f, 0.26f, 0.9f, BillboardText.Z_BORDER);
                    quad(solid, m, -hw, -bh, hw, 0, 0.05f, 0.08f, 0.06f, 1f);
                    tri(solid, m, -2.6f, 0, 2.6f, 0, 0, 3.8f, 0.05f, 0.08f, 0.06f, 1f);

                    // flush du fond AVANT le texte + offset Z vers la caméra (BillboardText) :
                    // sinon les lignes, au même z que la bulle, étaient masquées par le fond.
                    BillboardText.flush(context.consumers());
                    int ty = -bh + 3;
                    for (OrderedText l : lines) {
                        BillboardText.draw(tr, l, -tr.getWidth(l) / 2f, ty, 0xFFF2F7F4,
                                ms, context.consumers(), TextRenderer.TextLayerType.NORMAL, 0);
                        ty += 10;
                    }
                    ms.pop();
                    baseY += bh * sc + 0.12;
                }
            }

            // ── emote façon Clash Royale ──────────────────────────────
            if (eb != null) {
                long age = now - eb.start;
                float pop = popScale(age, EMOTE_LIFE);
                // gros rebond + balancement
                float bounce = 1f + 0.10f * (float) Math.sin(age * 0.012) * (age < 900 ? 1f : 0.35f);
                float sc = 0.026f * pop * bounce;
                if (sc > 0.001f) {
                    ms.push();
                    ms.translate(p.x - cp.x, p.y + baseY + 0.16 - cp.y, p.z - cp.z);
                    ms.multiply(cam.getRotation());
                    ms.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z
                            .rotationDegrees((float) Math.sin(age * 0.009) * 7f));
                    ms.scale(-sc, -sc, sc);
                    Matrix4f m = ms.peek().getPositionMatrix();

                    float u0 = (eb.id % 4) * 64 / 256f, v0 = (eb.id / 4) * 64 / 128f;
                    float u1 = u0 + 64 / 256f, v1 = v0 + 64 / 128f;
                    VertexConsumer tex = context.consumers().getBuffer(RenderLayer.getText(EMOTES_TEX));
                    float h = 13f;
                    // face avant + dos (uv miroir)
                    tex.vertex(m, -h, -2 * h, 0).color(255, 255, 255, 255).texture(u0, v0).light(0xF000F0);
                    tex.vertex(m, -h, 0, 0).color(255, 255, 255, 255).texture(u0, v1).light(0xF000F0);
                    tex.vertex(m, h, 0, 0).color(255, 255, 255, 255).texture(u1, v1).light(0xF000F0);
                    tex.vertex(m, h, -2 * h, 0).color(255, 255, 255, 255).texture(u1, v0).light(0xF000F0);
                    tex.vertex(m, h, -2 * h, 0).color(255, 255, 255, 255).texture(u0, v0).light(0xF000F0);
                    tex.vertex(m, h, 0, 0).color(255, 255, 255, 255).texture(u0, v1).light(0xF000F0);
                    tex.vertex(m, -h, 0, 0).color(255, 255, 255, 255).texture(u1, v1).light(0xF000F0);
                    tex.vertex(m, -h, -2 * h, 0).color(255, 255, 255, 255).texture(u1, v0).light(0xF000F0);
                    ms.pop();
                }
            }
        }
    }

    /** pseudos des coéquipiers de clan visibles de LOIN (taille constante à l'écran). */
    private static void renderClanTags(WorldRenderContext context, MinecraftClient mc) {
        if (CLAN_MATES.isEmpty()) return;
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;
        float tickDelta = context.tickCounter().getTickDelta(false);

        for (AbstractClientPlayerEntity pl : mc.world.getPlayers()) {
            if (!CLAN_MATES.contains(pl.getUuid())) continue;
            double dist = Math.sqrt(pl.squaredDistanceTo(cp.x, cp.y, cp.z));
            if (dist < 12) continue;                        // de près, le nametag vanilla suffit
            var p = pl.getLerpedPos(tickDelta);
            float sc = (float) (0.0016 * dist);            // taille ~constante à l'écran
            var name = HarborUi.t("⚔ " + pl.getGameProfile().getName());
            int tw = tr.getWidth(name);

            ms.push();
            ms.translate(p.x - cp.x, p.y + pl.getHeight() + 1.35 - cp.y, p.z - cp.z);
            ms.multiply(cam.getRotation());
            ms.scale(-sc, -sc, sc);
            // SEE_THROUGH : lisible à travers les murs. Offset Z vers la caméra
            // (BillboardText) pour rester net devant tout décor proche.
            BillboardText.draw(tr, name, -tw / 2f, -4, 0xFF5AE68C, ms, context.consumers(),
                    TextRenderer.TextLayerType.SEE_THROUGH, 0x50000000);
            if (dist > 30) {
                var d = HarborUi.t((int) dist + " m");
                BillboardText.draw(tr, d, -tr.getWidth(d) / 2f, 6, 0x90CFF5DC, ms, context.consumers(),
                        TextRenderer.TextLayerType.SEE_THROUGH, 0);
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
