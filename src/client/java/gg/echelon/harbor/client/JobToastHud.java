package gg.echelon.harbor.client;

import gg.echelon.harbor.network.JobLevelUpPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * TOAST « NIVEAU DE MÉTIER » — la version de gala de la famille
 * AchievementToastHud : bannière plus large, double liseré (or dehors,
 * accent métier dedans), éclat qui balaie la carte à l'entrée, son à deux
 * temps (tada puis pling grave). Aux paliers 10/25/50 le serveur marque le
 * toast « épique » : carte majorée + second balayage d'éclat.
 */
public final class JobToastHud {

    private static final int W = 236, H = 52, MS = 5200;
    private static final int EPIC_W = 268, EPIC_H = 62, EPIC_MS = 6400;

    private static final class Toast {
        final int job, level;
        final Text title, unlock;
        final boolean epic;
        final long spawnMs;
        boolean secondNote;
        Toast(int job, int level, String unlock, boolean epic) {
            this.job = job; this.level = level; this.epic = epic;
            this.title = Text.literal(JobsUi.EMOJI[job] + " " + JobsUi.name(job)
                    + " NIVEAU " + level).setStyle(HarborUi.BOLD);
            this.unlock = HarborUi.t(unlock);
            this.spawnMs = System.currentTimeMillis();
        }
        int w() { return epic ? EPIC_W : W; }
        int h() { return epic ? EPIC_H : H; }
        int life() { return epic ? EPIC_MS : MS; }
    }

    private static final Deque<Toast> TOASTS = new ArrayDeque<>();

    private JobToastHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(JobLevelUpPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> {
                    int job = Math.floorMod(payload.job(), JobsUi.COUNT);
                    synchronized (TOASTS) {
                        TOASTS.addLast(new Toast(job, payload.level(), payload.unlock(), payload.epic()));
                        while (TOASTS.size() > 3) TOASTS.removeFirst();
                    }
                    var sm = ctx.client().getSoundManager();
                    // temps 1 : tada (le pling grave suit à ~240 ms, cf. render)
                    sm.play(PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP,
                            payload.epic() ? 1.15f : 1.35f, 0.9f));
                }));
        ClientPerf.hud("job-toast", (ctx, tick) -> render(ctx));
    }

    /** aperçu pour l'éditeur de HUD. */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        HudAnchors.push(ctx, HudOptions.jobToast);
        float[] box = drawToast(ctx, mc.textRenderer,
                new Toast(0, 12, "Niv 15 : 750 Or", false), 0, 1f, 1f, 1f, -1f, sw);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.jobToast, sw, sh, box[0], box[1], box[2], box[3]);
    }

    /** une bannière ; retourne sa boîte {x,y,w,h}. {@code shine} ∈ [0..1] = balayage. */
    private static float[] drawToast(DrawContext ctx, net.minecraft.client.font.TextRenderer tr,
                                     Toast t, int yOff, float a, float in, float out,
                                     float shine, int sw) {
        int w = t.w(), h = t.h();
        int x = sw - 8 - (int) ((1f - in) * 70) - w + (int) ((1f - out) * 46);
        int y = 8 + yOff;
        int accent = JobsUi.color(t.job);

        // ombre + corps chanfreiné + DOUBLE liseré : or dehors, accent métier dedans
        HarborShaders.shadow(ctx, x + 1, y + 3, w - 2, h - 2, 8, 5f, mulA(0xB0000000, a));
        HarborShaders.key(ctx, x, y, w - 2, h - 2, 8f,
                mulA(0xFF000000 | HudOptions.jobToast.rgb(0x10181D), a), true);
        HarborShaders.outline(ctx, x, y, w - 2, h - 2, 8, 1.4f, mulA(0xFFF2B33D, a));
        HarborShaders.outline(ctx, x + 3, y + 3, w - 8, h - 8, 6, 1.1f, mulA(accent, a * 0.9f));

        // icône du métier sur pastille accent
        int isz = 16, ix = x + 11, iy = y + (h - 2 - isz) / 2;
        HarborShaders.rrect(ctx, ix - 3, iy - 3, isz + 6, isz + 6, 5, mulA(accent, a * 0.28f));
        ctx.drawItem(JobsUi.icon(t.job), ix, iy);

        int tx = x + 36;
        ctx.drawText(tr, t.title, tx, y + (t.epic ? 13 : 9), mulA(0xFFF2B33D, a), false);
        ctx.drawText(tr, t.unlock, tx, y + (t.epic ? 29 : 23) + 4, mulA(0xFFF2E9DA, a), false);

        // éclat : bande claire adoucie qui traverse la bannière (scissor = la carte)
        if (shine >= 0f && shine <= 1f) {
            int sx = x - 30 + (int) (shine * (w + 60));
            ctx.enableScissor(x, y, x + w - 2, y + h - 2);
            HarborShaders.rrect(ctx, sx, y - 6, 16, h + 12, 8,
                    mulA(0x66FFFFFF, a), 9f, 0f);
            ctx.disableScissor();
        }
        return new float[]{x, y, w - 2, h - 2};
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.jobToast.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        HudAnchors.push(ctx, HudOptions.jobToast);
        synchronized (TOASTS) {
            TOASTS.removeIf(t -> now - t.spawnMs > t.life());
            if (!TOASTS.isEmpty()) {
                int sw = ctx.getScaledWindowWidth();
                int yOff = 0;
                for (Toast t : TOASTS) {
                    long age = now - t.spawnMs;
                    // temps 2 du son : pling grave, une seule fois
                    if (!t.secondNote && age >= 240) {
                        t.secondNote = true;
                        mc.getSoundManager().play(PositionedSoundInstance.master(
                                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(),
                                t.epic ? 0.55f : 0.7f, 0.8f));
                    }
                    float in = age < 260 ? age / 260f : 1f;
                    in = 1 - (1 - in) * (1 - in);
                    float out = age > t.life() - 280 ? (t.life() - age) / 280f : 1f;
                    float a = MathHelper.clamp(Math.min(in, out), 0f, 1f);
                    if (a > 0f) {
                        // balayage 1 à l'entrée ; épique → second balayage à mi-vie
                        float shine = age < 900 ? (age - 180) / 720f : -1f;
                        if (t.epic && shine < 0f && age > 2400 && age < 3200)
                            shine = (age - 2400) / 800f;
                        drawToast(ctx, tr, t, yOff, a, in, out, shine, sw);
                    }
                    yOff += t.h() + 6;
                }
            }
        }
        HudAnchors.pop(ctx);
    }

    private static int mulA(int argb, float f) {
        int alpha = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
