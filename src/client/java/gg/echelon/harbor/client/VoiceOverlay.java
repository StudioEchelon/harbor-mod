package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * OVERLAY VOCAL — pilules en bas à gauche : tête de skin + pseudo + barres de
 * niveau qui dansent. Ta propre pilule (verte, 🎤) apparaît quand tu tiens V ;
 * micro refusé = pilule rouge. Style kit Harbor.
 */
public final class VoiceOverlay {

    private static final int PILL_H = 16;

    private VoiceOverlay() {}

    public static void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden || mc.getDebugHud().shouldShowDebugHud()) return;
        var tr = mc.textRenderer;
        long now = Util.getMeasuringTimeMs();
        int sh = ctx.getScaledWindowHeight();
        int y = sh - 44;

        // salon vocal actif : ROSTER du groupe (qui est avec toi, qui parle)
        var data = VoiceRoomsScreen.DATA;
        if (data.myRoom() >= 0) {
            for (var r : data.rooms()) {
                if (r.id() != data.myRoom()) continue;
                int rows = Math.min(r.members().size(), 6);
                int cardH = 20 + rows * 15 + 6;
                int cardW = 118;
                int cy = y - cardH + PILL_H;
                HarborShaders.rrect(ctx, 4, cy + 2, cardW, cardH, 10, 0xB0060B0F);
                HarborShaders.rrect(ctx, 4, cy, cardW, cardH, 10, 0xD812202B, 0, 0, 0.10f);
                HarborShaders.rrect(ctx, 4, cy, cardW, 17, 10, 0xFF2B5BE2, 0, 0, 0.08f);
                ctx.drawText(tr, HarborUi.t((r.isPrivate() ? "🔒 " : "🎧 ") + r.name()),
                        12, cy + 5, 0xFFF2E9DA, false);
                int my2 = cy + 21, shown = 0;
                for (var m : r.members()) {
                    if (shown++ >= 6) break;
                    boolean self = m.id().equals(mc.player.getUuid());
                    boolean talks = self ? Voice.isTalking()
                            : Voice.ACTIVE.containsKey(m.id())
                              && now - Voice.ACTIVE.get(m.id()) < 350;
                    float lvl = self ? Voice.selfLevel : Voice.LEVEL.getOrDefault(m.id(), 0f);
                    PlayerListEntry pe = mc.getNetworkHandler() != null
                            ? mc.getNetworkHandler().getPlayerListEntry(m.id()) : null;
                    if (pe != null) {
                        Identifier skin = pe.getSkinTextures().texture();
                        ctx.drawTexture(skin, 11, my2, 11, 11, 8f, 8f, 8, 8, 64, 64);
                        ctx.drawTexture(skin, 11, my2, 11, 11, 40f, 8f, 8, 8, 64, 64);
                    }
                    if (talks) {   // anneau cyan qui pulse quand ça parle
                        float g = 0.6f + 0.4f * Math.min(1f, lvl * 2.2f);
                        HarborShaders.outline(ctx, 10f, my2 - 1, 13, 13, 4,
                                1.4f, ((int) (0xFF * g) << 24) | 0x7CDFFF);
                    }
                    ctx.drawText(tr, HarborUi.t((self ? "★ " : "") + m.name()), 27, my2 + 2,
                            talks ? 0xFFAEE8FF : (Voice.MUTED.contains(m.id()) ? 0x66F2E9DA : 0xFFF2E9DA),
                            false);
                }
                if (r.members().size() > 6) {
                    ctx.drawText(tr, HarborUi.t("+" + (r.members().size() - 6)), 27, my2 + 15 * 6 - 13,
                            0x66F2E9DA, false);
                }
                y = cy - PILL_H - 3;   // les pilules suivantes s'empilent au-dessus de la carte
                break;
            }
        }

        // ── ta pilule ─────────────────────────────────────────────────
        if (Voice.isMicError()) {
            pill(ctx, 4, y, "Micro refusé", 0f, 0xC85A5A, mc.player.getUuid(), true);
            y -= PILL_H + 3;
        } else if (Voice.isTalking()) {
            pill(ctx, 4, y, mc.player.getGameProfile().getName(), Voice.selfLevel, 0x5AE68C,
                    mc.player.getUuid(), false);
            y -= PILL_H + 3;
        }

        // ── les autres (tri stable par nom) ───────────────────────────
        List<Map.Entry<UUID, Long>> speakers = new ArrayList<>(Voice.ACTIVE.entrySet());
        speakers.sort((a, b) -> Voice.NAMES.getOrDefault(a.getKey(), "")
                .compareTo(Voice.NAMES.getOrDefault(b.getKey(), "")));
        for (var e : speakers) {
            if (now - e.getValue() > 350) continue;   // plus de paquets = plus affiché
            pill(ctx, 4, y, Voice.NAMES.getOrDefault(e.getKey(), "?"),
                    Voice.LEVEL.getOrDefault(e.getKey(), 0f), 0x7CDFFF, e.getKey(), false);
            y -= PILL_H + 3;
        }
    }

    private static void pill(DrawContext ctx, int x, int y, String name, float level,
                             int accent, UUID uuid, boolean error) {
        MinecraftClient mc = MinecraftClient.getInstance();
        var tr = mc.textRenderer;
        var label = HarborUi.t(name);
        int barsW = 3 * 4 + 2;
        int w = 6 + 12 + 5 + tr.getWidth(label) + 6 + barsW + 6;

        // fond + liseré accent (pulse doux quand ça parle fort)
        float glow = 0.55f + 0.45f * Math.min(1f, level * 2.2f);
        ctx.fill(x, y, x + w, y + PILL_H, 0xC0081209);
        ctx.fill(x, y, x + w, y + 1, ((int) (0xE0 * glow) << 24) | accent);
        ctx.fill(x, y + PILL_H - 1, x + w, y + PILL_H, ((int) (0x70 * glow) << 24) | accent);
        ctx.fill(x, y, x + 1, y + PILL_H, ((int) (0xA0 * glow) << 24) | accent);

        // tête de skin (visage + calque chapeau), sinon icône
        PlayerListEntry entry = mc.getNetworkHandler() != null
                ? mc.getNetworkHandler().getPlayerListEntry(uuid) : null;
        int hx = x + 5, hy = y + 2;
        if (!error && entry != null) {
            Identifier skin = entry.getSkinTextures().texture();
            ctx.drawTexture(skin, hx, hy, 12, 12, 8f, 8f, 8, 8, 64, 64);
            ctx.drawTexture(skin, hx, hy, 12, 12, 40f, 8f, 8, 8, 64, 64);
        } else {
            ctx.drawText(tr, HarborUi.t(error ? "✖" : "🎤"), hx + 1, hy + 2, 0xFF000000 | accent, false);
        }

        ctx.drawText(tr, label, x + 22, y + 4, error ? 0xFFFFB0A8 : 0xFFF2F7F4, false);

        // 3 barres de niveau qui dansent
        int bx = x + w - 6 - barsW;
        long now = Util.getMeasuringTimeMs();
        for (int i = 0; i < 3; i++) {
            float th = i / 3f;                               // seuil de la barre
            float wobble = 0.85f + 0.15f * (float) Math.sin(now * 0.02 + i * 2.1);
            int max = 10;
            int h = level > th ? Math.max(2, (int) ((level - th) / (1 - th) * max * wobble)) : 2;
            h = Math.min(max, h);
            int by = y + PILL_H / 2 + h / 2;
            int col = level > th ? (0xFF000000 | accent) : 0x50FFFFFF;
            ctx.fill(bx + i * 4, by - h, bx + i * 4 + 2, by, col);
        }
    }
}
