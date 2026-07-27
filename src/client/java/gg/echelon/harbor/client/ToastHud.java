package gg.echelon.harbor.client;

import gg.echelon.harbor.network.AfkPayload;
import gg.echelon.harbor.network.ToastPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * TOASTS SDF « moddés » (confirmations d'action) empilés au-dessus de la hotbar
 * + petit indicateur AFK discret. Un toast = icône, libellé, liseré accent, avec
 * fondu d'entrée/sortie. Alimenté par {@link ToastPayload} / {@link AfkPayload},
 * en événementiel. Text traduit UNE fois à la réception (zéro alloc par frame).
 */
public final class ToastHud {

    private static final class Toast {
        final String icon;
        final Text label;
        final int accent;
        final long spawnMs;
        final int ms;
        Toast(String icon, Text label, int accent, int ms) {
            this.icon = icon; this.label = label; this.accent = accent; this.ms = ms;
            this.spawnMs = System.currentTimeMillis();
        }
    }

    private static final Deque<Toast> TOASTS = new ArrayDeque<>();
    private static volatile boolean afk = false;

    private ToastHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(ToastPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    Text label = payload.arg().isEmpty()
                            ? Text.translatable(payload.key()).setStyle(HarborUi.FONT)
                            : Text.translatable(payload.key(), payload.arg()).setStyle(HarborUi.FONT);
                    synchronized (TOASTS) {
                        TOASTS.addLast(new Toast(payload.icon(), label, payload.accent() | 0xFF000000, payload.ms()));
                        while (TOASTS.size() > 4) TOASTS.removeFirst();
                    }
                }));
        ClientPlayNetworking.registerGlobalReceiver(AfkPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> afk = payload.afk()));

        ClientPerf.hud("toast-hud", (ctx, tick) -> render(ctx));
    }

    /** aperçu pour l'éditeur de HUD : un toast factice, retourne sa boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        var tr = mc.textRenderer;
        Text label = Text.translatable("harbor.ui.hudedit.sample.toast").setStyle(HarborUi.FONT);
        HudAnchors.push(ctx, HudOptions.toast);
        float[] box = drawToast(ctx, tr, "✔", label, HarborUi.TEAL, 0, 1f);
        HudAnchors.pop(ctx);
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        return HudAnchors.mapBox(HudOptions.toast, sw, sh, box[0], box[1], box[2], box[3]);
    }

    /** un toast de la pile (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    private static float[] drawToast(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                     String icon, Text label, int accent, int i, float a) {
        int cx = ctx.getScaledWindowWidth() / 2;
        int baseY = ctx.getScaledWindowHeight() - 92;   // au-dessus barre de vie/hotbar
        int fullA = (int) (0xFF * a) << 24;

        int w = tr.getWidth(label) + 34;
        int h = 18;
        int x = cx - w / 2;
        int y = baseY - i * 22 - (int) ((1f - a) * 6);   // léger glissement d'entrée

        HarborShaders.rrect(ctx, x, y, w, h, 9, ((int) (0xE0 * a) << 24) | HudOptions.toast.rgb(0x0D181E));
        HarborShaders.rrect(ctx, x + 6, y + 4, 3, h - 8, 1.5f, fullA | (accent & 0x00FFFFFF));
        ctx.drawText(tr, HarborUi.t(icon), x + 13, y + 5, fullA | (accent & 0x00FFFFFF), false);
        ctx.drawText(tr, label, x + 26, y + 5, fullA | 0xF2E9DA, false);
        return new float[]{x, y, w, h};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.toast.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        // ── ancre + offset + échelle réglables (éditeur de HUD) ──
        HudAnchors.push(ctx, HudOptions.toast);

        // ── indicateur AFK discret (haut-centre) ──
        if (afk) {
            Text tag = Text.translatable("hud.harbor.afk").setStyle(HarborUi.FONT);
            int tw = tr.getWidth(tag) + 22;
            int tx = (ctx.getScaledWindowWidth() - tw) / 2, ty = 6;
            HarborShaders.rrect(ctx, tx, ty, tw, 15, 7, 0xC00D181E);
            HarborShaders.outline(ctx, tx, ty, tw, 15, 7, 1f, 0x668FD8FF);
            ctx.drawText(tr, HarborUi.t("⏾"), tx + 7, ty + 4, 0xFF8FD8FF, false);
            ctx.drawText(tr, tag, tx + 18, ty + 4, 0xFFDCE6F0, false);
        }

        // ── pile de toasts (au-dessus de la hotbar) ──
        synchronized (TOASTS) {
            TOASTS.removeIf(t -> now - t.spawnMs > t.ms);
            if (!TOASTS.isEmpty()) {
                int i = 0;
                for (Toast t : TOASTS) {
                    long age = now - t.spawnMs;
                    float a = age < 180 ? age / 180f : (age > t.ms - 220 ? (t.ms - age) / 220f : 1f);
                    a = MathHelper.clamp(a, 0f, 1f);
                    if (a <= 0f) { i++; continue; }
                    drawToast(ctx, tr, t.icon, t.label, t.accent, i, a);
                    i++;
                }
            }
        }

        HudAnchors.pop(ctx);
    }
}
