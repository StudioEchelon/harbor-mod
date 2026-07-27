package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.MeleeFeel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/**
 * JAUGE DE COMBO — petit compteur « xN COMBO » qui apparaît sous le réticule
 * en enchaînant les coups, avec une barre de fenêtre qui se vide (temps restant
 * pour continuer le combo). Fond SDF arrondi (pattern soif : {@link HarborShaders#rrect}).
 * Purement HUD : lit l'état de {@link MeleeFeel}.
 */
public final class ComboHud {

    private ComboHud() {}

    private static final long VISIBLE_MS = 3000;   // aligné sur la fenêtre serveur (60 ticks)

    public static void render(DrawContext ctx) {
        var mc = MinecraftClient.getInstance();
        if (!gg.echelon.harbor.client.HudOptions.combo.visible) return;
        if (mc.player == null || mc.options.hudHidden || mc.currentScreen != null) return;
        if (MeleeFeel.combo < 2) return;   // on affiche à partir de x2

        long since = System.currentTimeMillis() - MeleeFeel.comboAtMs;
        if (since > VISIBLE_MS) return;

        float remain = 1f - since / (float) VISIBLE_MS;     // 1 → 0 (barre qui se vide)
        float in = MathHelper.clamp(since / 120f, 0f, 1f);  // petit pop d'apparition
        float pulse = 1f + 0.12f * (1f - MathHelper.clamp(since / 200f, 0f, 1f));

        gg.echelon.harbor.client.HudAnchors.push(ctx, gg.echelon.harbor.client.HudOptions.combo);
        draw(ctx, MeleeFeel.combo, remain, in, pulse);
        gg.echelon.harbor.client.HudAnchors.pop(ctx);
    }

    /** aperçu pour l'éditeur de HUD : « x4 COMBO » factice, retourne sa boîte écran. */
    public static float[] renderPreview(DrawContext ctx) {
        var o = gg.echelon.harbor.client.HudOptions.combo;
        gg.echelon.harbor.client.HudAnchors.push(ctx, o);
        float[] box = draw(ctx, 4, 0.65f, 1f, 1f);
        gg.echelon.harbor.client.HudAnchors.pop(ctx);
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        return gg.echelon.harbor.client.HudAnchors.mapBox(o, sw, sh, box[0], box[1], box[2], box[3]);
    }

    /** la jauge (repère par défaut) ; retourne sa boîte {x,y,w,h}. */
    private static float[] draw(DrawContext ctx, int combo, float remain, float in, float pulse) {
        var mc = MinecraftClient.getInstance();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float cx = sw / 2f;
        float y = sh / 2f + 22;   // juste sous le réticule

        float w = (46 + combo * 2) * pulse;
        float h = 15f * in;
        if (h < 2f) return new float[]{cx - w / 2f, y, w, 15f};
        float x = cx - w / 2f;

        float fade = MathHelper.clamp(remain * 3f, 0f, 1f);   // fondu sur la fin de fenêtre
        // fond sombre arrondi (teinte réglable dans l'éditeur de HUD)
        HarborShaders.rrect(ctx, x, y, w, h, 6f, ((int) (fade * 210) << 24)
                | gg.echelon.harbor.client.HudOptions.combo.rgb(0x14181C), 2.2f, 0f);
        // barre de fenêtre (temps restant) — ambre → rouge quand ça se vide
        int barColor = remain > 0.4f ? 0xFFC24A : 0xFF6A4A;
        HarborShaders.rrect(ctx, x + 3, y + h - 4, Math.max(1f, (w - 6) * remain), 2.5f,
                1.2f, ((int) (fade * 224) << 24) | (barColor & 0xFFFFFF), 1.2f, 0f);

        // texte « xN COMBO »
        Text label = Text.translatable("hud.harbor.combo", combo);
        int tw = mc.textRenderer.getWidth(label);
        int textArgb = ((int) (fade * 255) << 24) | 0xF3E9D2;
        ctx.drawText(mc.textRenderer, label, (int) (cx - tw / 2f), (int) (y + 3), textArgb, true);
        return new float[]{x, y, w, h};
    }
}
