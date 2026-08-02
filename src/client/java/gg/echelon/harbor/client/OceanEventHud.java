package gg.echelon.harbor.client;

import gg.echelon.harbor.network.OceanEventPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * Bannière HUD des ÉVÉNEMENTS OCÉAN : nom + timer + barre de progression,
 * en haut de l'écran. Alimentée par {@link OceanEventPayload} (état stocké
 * dans {@link #ACTIVE}). Style volontairement simple — fond sombre translucide
 * arrondi via {@link HarborShaders}, typo {@link HarborUi#FONT}.
 */
public final class OceanEventHud {

    /** dernier état reçu du serveur (null = pas d'événement). */
    public record State(int eventId, int phase, int secondsLeft, int totalSeconds, long receivedMs) {}

    public static volatile State ACTIVE = null;

    private static final String[] KEYS = {
            "event.harbor.ocean.debris",
            "event.harbor.ocean.frenzy",
            "event.harbor.ocean.wave",
            "event.harbor.ocean.merchant",
    };
    private static final int[] ACCENTS = {
            HarborUi.YELLOW,    // pluie de débris
            HarborUi.TEAL,      // frénésie
            HarborUi.RED,       // vague scélérate
            HarborUi.LILAC,     // marchand fantôme
    };

    private OceanEventHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(OceanEventPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> ACTIVE = new State(
                        payload.eventId(), payload.phase(), payload.secondsLeft(),
                        Math.max(1, payload.extra()), System.currentTimeMillis())));
        ClientPerf.hud("ocean-event-hud", (ctx, tick) -> render(ctx));
    }

    /** aperçu pour l'éditeur de HUD : bannière factice, retourne sa boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        HudAnchors.push(ctx, HudOptions.oceanEvent);
        float[] box = drawBanner(ctx, mc.textRenderer,
                Text.translatable(KEYS[1]).setStyle(HarborUi.FONT), "2:30", ACCENTS[1], ACCENTS[1], 0.62f);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.oceanEvent, sw, sh, box[0], box[1], box[2], box[3]);
    }

    /** la bannière (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    private static float[] drawBanner(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                      Text name, String timerStr, int accent, int dot, float frac) {
        Text timer = HarborUi.t(timerStr);
        int nameW = tr.getWidth(name), timerW = tr.getWidth(timer);

        int w = Math.max(170, nameW + timerW + 48);
        int h = 30;
        int x = (ctx.getScaledWindowWidth() - w) / 2, y = 8;

        // style HUD unifié : panneau noir translucide arrondi, aucun ornement
        HarborShaders.rrect(ctx, x, y, w, h, 6, 0x99000000 | HudOptions.oceanEvent.rgb(0x000000));

        ctx.drawText(tr, name, x + 11, y + 6, 0xFFFFFFFF, false);
        ctx.drawText(tr, timer, x + w - 11 - timerW, y + 6, 0xFFB9C6CE, false);

        // barre de progression (temps restant)
        int bx = x + 11, bw = w - 22;
        HarborShaders.rrect(ctx, bx, y + h - 9, bw, 4, 2, 0x30FFFFFF);
        if (frac > 0f) HarborShaders.rrect(ctx, bx, y + h - 9, bw * frac, 4, 2, dot);
        return new float[]{x, y, w, h};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.oceanEvent.visible) return;
        State s = ACTIVE;
        if (s == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        long now = System.currentTimeMillis();

        // fin d'événement : la bannière reste 2,5 s puis disparaît
        if (s.phase() == 2 && now - s.receivedMs() > 2500) { ACTIVE = null; return; }
        // filet de sécurité : plus de nouvelles du serveur depuis 5 s → on range
        if (now - s.receivedMs() > 5000) { ACTIVE = null; return; }

        // ── ancre + offset + échelle réglables (éditeur de HUD) ──
        HudAnchors.push(ctx, HudOptions.oceanEvent);

        int id = MathHelper.clamp(s.eventId(), 0, KEYS.length - 1);
        int accent = ACCENTS[id];
        // timer lissé entre deux paquets (le serveur émet 1×/s)
        float secs = s.phase() == 2 ? 0f
                : Math.max(0f, s.secondsLeft() - (now - s.receivedMs()) / 1000f);

        var tr = mc.textRenderer;
        Text name = Text.translatable(KEYS[id]).setStyle(HarborUi.FONT);
        String timerStr = s.phase() == 2 ? "✔" : String.format("%d:%02d", (int) secs / 60, (int) secs % 60);

        // pastille accent (pulse pendant l'alerte de la vague : phase 0)
        int dot = accent;
        if (s.phase() == 0 && id == 2) {
            float pulse = 0.55f + 0.45f * (float) Math.sin(now * 0.012);
            int alpha = (int) (pulse * 255) << 24;
            dot = (accent & 0x00FFFFFF) | alpha;
        }

        float frac = MathHelper.clamp(secs / s.totalSeconds(), 0f, 1f);
        drawBanner(ctx, tr, name, timerStr, accent, dot, frac);

        HudAnchors.pop(ctx);
    }
}
