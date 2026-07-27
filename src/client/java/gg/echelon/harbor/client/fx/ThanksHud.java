package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.client.HudOptions;
import gg.echelon.harbor.network.ThanksPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * HUD de remerciement de soutien (achat boutique / vote), DA Harbor SDF.
 *
 * <p>Deux formes, pilotées par {@link ThanksPayload#self()} :
 * <ul>
 *   <li><b>self</b> (l'acheteur) : grand bandeau centré en haut de l'écran,
 *       « Merci ‹Pseudo› pour ton soutien ! » + récompense, slide+fade ~5 s,
 *       liseré vert (or pour un vote), fines particules SDF.</li>
 *   <li><b>broadcast</b> (les autres) : petit toast discret en haut à droite,
 *       « ‹Pseudo› a soutenu le serveur ! ».</li>
 * </ul>
 *
 * <p>Alimenté par {@link ThanksPayload} (événementiel). Le Text est construit UNE
 * fois à la réception (zéro alloc par frame). Un seul VertexConsumer à la fois.
 */
public final class ThanksHud {

    private static final int NAVY  = 0x0D181E;
    private static final int GREEN = 0x5AE68C;
    private static final int GOLD  = 0xFFD060;
    private static final int CREAM = 0xF2E9DA;
    private static final long BANNER_MS = 5200L;
    private static final long TOAST_MS  = 4200L;

    /** grand bandeau de l'acheteur (un seul à la fois, remplacé si nouveau). */
    private static final class Banner {
        final Text line1;       // « Merci ‹Pseudo› … »
        final Text line2;       // récompense
        final int accent;       // vert (achat) / or (vote)
        final long spawnMs;
        Banner(Text l1, Text l2, int accent) {
            this.line1 = l1; this.line2 = l2; this.accent = accent;
            this.spawnMs = System.currentTimeMillis();
        }
    }

    /** petit toast de soutien d'un autre joueur. */
    private static final class SupportToast {
        final Text label;
        final int accent;
        final long spawnMs;
        SupportToast(Text label, int accent) {
            this.label = label; this.accent = accent;
            this.spawnMs = System.currentTimeMillis();
        }
    }

    private static volatile Banner banner;
    private static final Deque<SupportToast> TOASTS = new ArrayDeque<>();

    private ThanksHud() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(ThanksPayload.ID, (payload, ctx) ->
                ctx.client().execute(() -> receive(payload)));
        ClientPerf.hud("thanks-hud", (ctx, tick) -> render(ctx));
    }

    private static void receive(ThanksPayload p) {
        boolean vote = "vote".equals(p.kind());
        int accent = vote ? GOLD : GREEN;
        if (p.self()) {
            String key = vote ? "hud.harbor.thanks.vote_self" : "hud.harbor.thanks.shop_self";
            Text l1 = Text.translatable(key, p.pseudo()).setStyle(HarborUi.TITLE);
            Text l2 = Text.literal(p.rewardLabel()).setStyle(HarborUi.FONT);
            banner = new Banner(l1, l2, accent);
        } else {
            Text label = Text.translatable("hud.harbor.thanks.support", p.pseudo()).setStyle(HarborUi.FONT);
            synchronized (TOASTS) {
                TOASTS.addLast(new SupportToast(label, accent));
                while (TOASTS.size() > 4) TOASTS.removeFirst();
            }
        }
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.thanks.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var tr = mc.textRenderer;
        long now = System.currentTimeMillis();

        // ── échelle réglable, ancrée en haut-centre (coin du bandeau principal) ──
        int sw0 = ctx.getScaledWindowWidth();
        float scale = HudOptions.thanks.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(sw0 / 2f, 0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(-sw0 / 2f, 0, 0);

        renderBanner(ctx, tr, now);
        renderToasts(ctx, tr, now);

        ctx.getMatrices().pop();
    }

    private static void renderBanner(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, long now) {
        Banner b = banner;
        if (b == null) return;
        long age = now - b.spawnMs;
        if (age > BANNER_MS) { banner = null; return; }

        // fondu + glissement : entrée 260 ms, sortie 400 ms
        float a = age < 260 ? age / 260f : (age > BANNER_MS - 400 ? (BANNER_MS - age) / 400f : 1f);
        a = MathHelper.clamp(a, 0f, 1f);
        if (a <= 0f) return;

        int w1 = tr.getWidth(b.line1);
        int w2 = tr.getWidth(b.line2);
        int inner = Math.max(w1, w2);
        int w = inner + 44;
        int h = 42;
        int cx = ctx.getScaledWindowWidth() / 2;
        int x = cx - w / 2;
        int y = 18 - (int) ((1f - a) * 10);            // léger slide vertical d'entrée
        int accent = ((int) (0xFF * a) << 24) | (b.accent & 0x00FFFFFF);

        // ombre douce + panneau navy + liseré accent
        HarborShaders.shadow(ctx, x - 2, y + 2, w + 4, h + 4, 13, 7f, (int) (0x66 * a) << 24);
        HarborShaders.rrect(ctx, x, y, w, h, 12, ((int) (0xEE * a) << 24) | NAVY);
        HarborShaders.outline(ctx, x, y, w, h, 12, 1.5f, ((int) (0xCC * a) << 24) | (b.accent & 0x00FFFFFF));
        // barre accent à gauche
        HarborShaders.rrect(ctx, x + 8, y + 9, 3, h - 18, 1.5f, accent);

        // confettis SDF discrets aux coins (pulsation légère)
        float pulse = 0.5f + 0.5f * (float) Math.sin(age / 220.0);
        int cA = (int) (0x99 * a * pulse) << 24;
        HarborShaders.rrect(ctx, x + w - 14, y + 8, 4, 4, 2, cA | (b.accent & 0x00FFFFFF));
        HarborShaders.rrect(ctx, x + w - 22, y + h - 12, 3, 3, 1.5f, cA | (GREEN & 0x00FFFFFF));
        HarborShaders.rrect(ctx, x + 16, y + h - 11, 3, 3, 1.5f, cA | (GOLD & 0x00FFFFFF));

        ctx.drawText(tr, b.line1, cx - w1 / 2, y + 9, ((int) (0xFF * a) << 24) | CREAM, false);
        ctx.drawText(tr, b.line2, cx - w2 / 2, y + 25, accent, false);
    }

    private static void renderToasts(DrawContext ctx, net.minecraft.client.font.TextRenderer tr, long now) {
        synchronized (TOASTS) {
            TOASTS.removeIf(t -> now - t.spawnMs > TOAST_MS);
            if (TOASTS.isEmpty()) return;
            int right = ctx.getScaledWindowWidth() - 6;
            int baseY = 70;
            int i = 0;
            for (SupportToast t : TOASTS) {
                long age = now - t.spawnMs;
                float a = age < 200 ? age / 200f : (age > TOAST_MS - 300 ? (TOAST_MS - age) / 300f : 1f);
                a = MathHelper.clamp(a, 0f, 1f);
                if (a <= 0f) { i++; continue; }

                int w = tr.getWidth(t.label) + 26;
                int h = 16;
                int x = right - w + (int) ((1f - a) * 8);   // glissement depuis la droite
                int y = baseY + i * 20;
                int accent = ((int) (0xFF * a) << 24) | (t.accent & 0x00FFFFFF);

                HarborShaders.rrect(ctx, x, y, w, h, 8, ((int) (0xD8 * a) << 24) | NAVY);
                HarborShaders.rrect(ctx, x + 6, y + 4, 3, h - 8, 1.5f, accent);
                ctx.drawText(tr, HarborUi.t("♥"), x + 12, y + 4, accent, false);
                ctx.drawText(tr, t.label, x + 22, y + 4, ((int) (0xFF * a) << 24) | CREAM, false);
                i++;
            }
        }
    }
}
