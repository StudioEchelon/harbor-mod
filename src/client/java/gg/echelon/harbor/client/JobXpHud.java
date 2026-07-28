package gg.echelon.harbor.client;

import gg.echelon.harbor.network.JobXpPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * MICRO-BARRE D'XP DE MÉTIER — flash discret au-dessus de la hotbar à chaque
 * gain : la jauge glisse de l'ancienne fraction vers la nouvelle (~300 ms),
 * « +12 ⛏ MINEUR » en petit au-dessus, puis tout s'efface (~1,5 s). Les gains
 * rapprochés s'accumulent dans la même fenêtre. Zéro allocation par frame :
 * le libellé n'est reconstruit qu'à la réception d'un payload.
 */
public final class JobXpHud {

    private static final int BAR_W = 140, BAR_H = 5;
    private static final int LIFE_MS = 1500, FADE_IN = 120, FADE_OUT = 320, SLIDE_MS = 300;

    // état courant (un seul flash à la fois — le dernier métier gagné l'emporte)
    private static int job = -1, level, gained;
    private static float fromFrac, toFrac;
    private static long shownMs, slideMs;
    private static Text label = Text.empty();

    private JobXpHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(JobXpPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    long now = System.currentTimeMillis();
                    boolean chain = payload.job() == job && now - shownMs < LIFE_MS;
                    float cur = chain ? curFrac(now) : frac(payload);
                    gained = chain ? gained + payload.amount() : payload.amount();
                    if (chain && payload.level() > level) cur = 0f;  // niveau passé → repart de 0
                    job = Math.floorMod(payload.job(), JobsUi.COUNT);
                    level = payload.level();
                    JobTooltipStyle.note(job, level);   // ligne de déblocage des tooltips
                    fromFrac = chain ? cur : Math.max(0f, frac(payload) - progressDelta(payload));
                    toFrac = frac(payload);
                    label = HarborUi.t("+" + gained + " " + JobsUi.EMOJI[job] + " " + JobsUi.name(job));
                    shownMs = now;
                    slideMs = now;
                }));
        ClientPerf.hud("job-xp", (ctx, tick) -> render(ctx));
    }

    private static float frac(JobXpPayload p) {
        return p.xpNeed() <= 0 ? 1f : MathHelper.clamp(p.xpIn() / (float) p.xpNeed(), 0f, 1f);
    }

    /** fraction de départ estimée (gain retranché) pour animer même le 1er flash. */
    private static float progressDelta(JobXpPayload p) {
        return p.xpNeed() <= 0 ? 0f : p.amount() / (float) p.xpNeed();
    }

    private static float curFrac(long now) {
        float t = MathHelper.clamp((now - slideMs) / (float) SLIDE_MS, 0f, 1f);
        t = 1 - (1 - t) * (1 - t);
        return MathHelper.lerp(t, fromFrac, toFrac);
    }

    /** aperçu pour l'éditeur de HUD. */
    public static float[] renderPreview(DrawContext ctx) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        HudAnchors.push(ctx, HudOptions.jobXp);
        float[] box = draw(ctx, 0, 12, HarborUi.t("+12 ⛏ MINEUR"), 0.62f, 1f, sw, sh);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.jobXp, sw, sh, box[0], box[1], box[2], box[3]);
    }

    private static float[] draw(DrawContext ctx, int jb, int lv, Text lbl,
                                float fill, float a, int sw, int sh) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int x = (sw - BAR_W) / 2, y = sh - 64;
        int accent = JobsUi.color(jb);

        // cuve + remplissage + fin liseré
        HarborShaders.rrect(ctx, x, y, BAR_W, BAR_H, 2.5f, mulA(0xC0101418, a));
        if (fill > 0f)
            HarborShaders.rrect(ctx, x + 1, y + 1, (BAR_W - 2) * MathHelper.clamp(fill, 0f, 1f),
                    BAR_H - 2, 1.5f, mulA(accent, a));
        HarborShaders.outline(ctx, x, y, BAR_W, BAR_H, 2.5f, 1f, mulA(accent, a * 0.5f));

        // « +12 ⛏ MINEUR » à 75 %, centré au-dessus, + « Niv N » à droite
        var tr = mc.textRenderer;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + BAR_W / 2f, y - 6, 0);
        ctx.getMatrices().scale(0.75f, 0.75f, 1f);
        ctx.drawText(tr, lbl, -tr.getWidth(lbl) / 2, -tr.fontHeight / 2, mulA(accent, a), false);
        ctx.getMatrices().pop();
        return new float[]{x, y - 12, BAR_W, BAR_H + 12};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.jobXp.visible || job < 0) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        long now = System.currentTimeMillis();
        long age = now - shownMs;
        if (age > LIFE_MS) return;

        float in = age < FADE_IN ? age / (float) FADE_IN : 1f;
        float out = age > LIFE_MS - FADE_OUT ? (LIFE_MS - age) / (float) FADE_OUT : 1f;
        float a = MathHelper.clamp(Math.min(in, out), 0f, 1f);
        if (a <= 0f) return;

        HudAnchors.push(ctx, HudOptions.jobXp);
        draw(ctx, job, level, label, curFrac(now), a,
                ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        HudAnchors.pop(ctx);
    }

    private static int mulA(int argb, float f) {
        int alpha = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
