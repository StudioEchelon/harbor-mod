package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.Sprite;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * EFFETS DE POTION — liste compacte des effets actifs : icône vanilla (le
 * {@code StatusEffectSpriteManager}, donc les icônes que le joueur connaît),
 * nom + niveau, temps restant, triés par durée CROISSANTE (ce qui va expirer
 * en premier est en haut, c'est l'info utile en combat).
 *
 * <p>SEUL overlay de la fournée VISIBLE par défaut : il remplace l'affichage
 * vanilla encombrant du coin haut-droit de l'inventaire par quelque chose de
 * lisible en jeu, sans rien coûter à qui n'a pas d'effet actif (liste vide =
 * rien à l'écran).
 *
 * <p>Zéro allocation par frame : la liste est reconstruite au tick client dans
 * un POOL de {@link Row} réutilisées, et le {@link Text} d'une ligne n'est
 * réalloué que si sa chaîne a changé — donc au plus une fois par seconde et
 * par effet, jamais 60 fois.
 */
public final class EffectsHud {

    private static final int NAVY = 0x0D181E, CREAM = 0xF2E9DA, GOLD = 0xF2B33D, RED = 0xE0705C;
    private static final int ICON = 16, ROW_H = 18, PAD = 4;

    private EffectsHud() {}

    /** une ligne réutilisée d'un tick à l'autre (jamais réallouée). */
    private static final class Row {
        Sprite sprite;
        String raw = "";
        Text text = HarborUi.t("");
        int color = CREAM;
        void set(Sprite sp, String s, int c) {
            sprite = sp;
            if (!s.equals(raw)) { raw = s; text = Text.literal(s).setStyle(HarborUi.FONT); }
            color = c;
        }
    }

    /** pool : grandit jusqu'au nombre max d'effets vus, ne rétrécit jamais. */
    private static final List<Row> POOL = new ArrayList<>();
    /** lignes réellement actives ce tick (indices 0..count-1 du pool). */
    private static volatile int count = 0;
    private static volatile int boxW = 0;

    /** tampon de tri réutilisé — pas de nouvelle liste par tick. */
    private static final List<StatusEffectInstance> SORT = new ArrayList<>();
    private static final Comparator<StatusEffectInstance> BY_DURATION =
            Comparator.comparingInt(e -> e.isInfinite() ? Integer.MAX_VALUE : e.getDuration());

    public static void init() {
        ClientPerf.tick("effects-hud-calc", EffectsHud::refresh);
        ClientPerf.hud("effects-hud", (ctx, t) -> render(ctx));
    }

    private static void refresh(MinecraftClient mc) {
        if (!HudOptions.effects.visible || mc.player == null) { count = 0; return; }
        SORT.clear();
        SORT.addAll(mc.player.getStatusEffects());
        if (SORT.isEmpty()) { count = 0; return; }
        SORT.sort(BY_DURATION);

        var sprites = mc.getStatusEffectSpriteManager();
        TextRenderer tr = mc.textRenderer;
        int n = 0, w = 0;
        for (StatusEffectInstance e : SORT) {
            while (POOL.size() <= n) POOL.add(new Row());
            Row r = POOL.get(n);
            String name = e.getEffectType().value().getName().getString();
            int lvl = e.getAmplifier();
            String label = (lvl > 0 ? name + " " + roman(lvl + 1) : name) + "  " + time(e);
            // rouge quand il reste moins de 10 s (l'effet va tomber), or sous 30 s
            int rest = e.isInfinite() ? Integer.MAX_VALUE : e.getDuration();
            r.set(sprites.getSprite(e.getEffectType()), label,
                    rest < 200 ? RED : rest < 600 ? GOLD : CREAM);
            w = Math.max(w, tr.getWidth(r.text));
            n++;
        }
        SORT.clear();
        boxW = ICON + PAD * 3 + w;
        count = n;
    }

    private static String roman(int n) {
        return switch (n) {
            case 1 -> "I"; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; case 5 -> "V";
            case 6 -> "VI"; case 7 -> "VII"; case 8 -> "VIII";
            default -> "x" + n;
        };
    }

    private static String time(StatusEffectInstance e) {
        if (e.isInfinite()) return "∞";
        int s = e.getDuration() / 20;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    private static void render(DrawContext ctx) {
        HudOptions.Hud o = HudOptions.effects;
        if (!o.visible || count == 0) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        HudAnchors.push(ctx, o);
        float[] p = base(ctx, boxW);
        drawRows(ctx, mc.textRenderer, o, p[0], p[1], POOL, count, boxW);
        HudAnchors.pop(ctx);
    }

    /** position naturelle : haut-DROITE, sous le bord (ancre TR). */
    private static float[] base(DrawContext ctx, int w) {
        return new float[]{ctx.getScaledWindowWidth() - w - 4, 4};
    }

    private static void drawRows(DrawContext ctx, TextRenderer tr, HudOptions.Hud o,
                                 float x, float y, List<Row> rows, int n, int w) {
        float h = n * ROW_H + PAD;
        // style HUD unifié : panneau noir translucide arrondi
        HarborShaders.rrect(ctx, x, y, w, h, 6f, 0x99000000 | o.rgb(0x000000));
        for (int i = 0; i < n; i++) {
            Row r = rows.get(i);
            float ry = y + PAD / 2f + i * ROW_H;
            if (r.sprite != null) ctx.drawSprite((int) (x + PAD), (int) (ry + 1), 0, ICON, ICON, r.sprite);
            ctx.drawText(tr, r.text, (int) (x + PAD * 2 + ICON), (int) (ry + 5),
                    0xFF000000 | r.color, false);
        }
    }

    /** aperçu pour l'éditeur : deux effets factices (le HUD est souvent vide). */
    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudOptions.Hud o = HudOptions.effects;
        if (count > 0) {
            HudAnchors.push(ctx, o);
            float[] p = base(ctx, boxW);
            drawRows(ctx, mc.textRenderer, o, p[0], p[1], POOL, count, boxW);
            HudAnchors.pop(ctx);
            return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                    p[0], p[1], boxW, count * ROW_H + PAD);
        }
        // aucun effet actif : plaque factice, sinon l'élément serait insaisissable
        List<Row> fake = new ArrayList<>();
        Row a = new Row(); a.set(null, HarborUi.tr("harbor.ui.hudedit.sample.effect1"), CREAM);
        Row b = new Row(); b.set(null, HarborUi.tr("harbor.ui.hudedit.sample.effect2"), GOLD);
        fake.add(a); fake.add(b);
        int w = ICON + PAD * 3 + Math.max(mc.textRenderer.getWidth(a.text),
                                          mc.textRenderer.getWidth(b.text));
        HudAnchors.push(ctx, o);
        float[] p = base(ctx, w);
        drawRows(ctx, mc.textRenderer, o, p[0], p[1], fake, 2, w);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                p[0], p[1], w, 2 * ROW_H + PAD);
    }
}
