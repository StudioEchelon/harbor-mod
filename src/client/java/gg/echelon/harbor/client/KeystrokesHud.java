package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;

/**
 * KEYSTROKES — le petit pavé de touches qui s'allument (classique Lunar). Les
 * libellés sont lus sur les VRAIES touches liées ({@code options.forwardKey}…)
 * via {@link KeyBinding#getBoundKeyLocalizedText()} : un joueur AZERTY voit
 * ZQSD, un joueur qui a remappé voit son remappage — jamais de WASD en dur.
 *
 * <p>Zéro allocation par frame : les libellés ne changent qu'à un rebind, donc
 * ils sont relus au tick avec garde d'égalité (patron {@link PvpHuds.Line}).
 * L'état pressé/relâché, lui, est un simple booléen lu à la frame.
 *
 * <p>Masqué par défaut. Ancre par défaut : milieu-GAUCHE (« défaut à gauche »).
 */
public final class KeystrokesHud {

    private static final int NAVY = 0x0D181E, CREAM = 0xF2E9DA, INK = 0x17130E;
    private static final int KEY = 18, GAP = 2;
    /** largeur du pavé : 3 touches + 2 gouttières. */
    private static final int W = KEY * 3 + GAP * 2;
    /** hauteur : rangée F, rangée LBR, rangée clics, barre de saut. */
    private static final int H = KEY * 4 + GAP * 3;

    private KeystrokesHud() {}

    /** un libellé de touche mis en cache (relu au tick, réalloué au changement). */
    private static final class Cap {
        String raw = "";
        Text text = HarborUi.t("");
        void set(String s) {
            if (!s.equals(raw)) { raw = s; text = Text.literal(s).setStyle(HarborUi.BOLD); }
        }
    }

    private static final Cap FWD = new Cap(), BACK = new Cap(), LEFT = new Cap(), RIGHT = new Cap();
    private static final Cap JUMP = new Cap(), LMB = new Cap(), RMB = new Cap();

    public static void init() {
        ClientPerf.tick("keystrokes-caps", KeystrokesHud::refresh);
        ClientPerf.hud("keystrokes-hud", (ctx, t) -> render(ctx));
    }

    /** relit les touches liées + les compteurs de clics (20 Hz). */
    private static void refresh(MinecraftClient mc) {
        if (!HudOptions.keystrokes.visible) return;
        var o = mc.options;
        FWD.set(cap(o.forwardKey));
        BACK.set(cap(o.backKey));
        LEFT.set(cap(o.leftKey));
        RIGHT.set(cap(o.rightKey));
        JUMP.set(HarborUi.tr("harbor.hud.keystrokes.jump"));
        // les pavés de clic affichent le CPS courant — l'info la plus utile en PvP
        LMB.set(String.valueOf(PvpHuds.cpsLeft));
        RMB.set(String.valueOf(PvpHuds.cpsRight));
    }

    /** libellé court de la touche liée (1 à 3 signes : « Z », « ⇧ », « Alt »). */
    private static String cap(KeyBinding k) {
        String s = k.getBoundKeyLocalizedText().getString();
        return s.length() <= 3 ? s.toUpperCase(java.util.Locale.ROOT)
                : s.substring(0, 3).toUpperCase(java.util.Locale.ROOT);
    }

    private static void render(DrawContext ctx) {
        HudOptions.Hud o = HudOptions.keystrokes;
        if (!o.visible) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        var opt = mc.options;
        HudAnchors.push(ctx, o);
        draw(ctx, mc.textRenderer, o, base(ctx),
                opt.forwardKey.isPressed(), opt.leftKey.isPressed(),
                opt.backKey.isPressed(), opt.rightKey.isPressed(),
                opt.jumpKey.isPressed(), opt.attackKey.isPressed(), opt.useKey.isPressed());
        HudAnchors.pop(ctx);
    }

    /** position naturelle : bord gauche, centrée verticalement (ancre ML). */
    private static float[] base(DrawContext ctx) {
        return new float[]{4, ctx.getScaledWindowHeight() / 2f - H / 2f};
    }

    public static float[] renderPreview(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        HudOptions.Hud o = HudOptions.keystrokes;
        if (FWD.raw.isEmpty()) refreshSample();
        HudAnchors.push(ctx, o);
        float[] p = base(ctx);
        draw(ctx, mc.textRenderer, o, p, true, false, false, true, false, true, false);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(o, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(),
                p[0], p[1], W, H);
    }

    /** l'aperçu peut s'ouvrir avant le premier tick : on amorce les libellés. */
    private static void refreshSample() {
        MinecraftClient mc = MinecraftClient.getInstance();
        var o = mc.options;
        FWD.set(cap(o.forwardKey)); BACK.set(cap(o.backKey));
        LEFT.set(cap(o.leftKey)); RIGHT.set(cap(o.rightKey));
        JUMP.set(HarborUi.tr("harbor.hud.keystrokes.jump"));
        LMB.set("8"); RMB.set("2");
    }

    private static void draw(DrawContext ctx, TextRenderer tr, HudOptions.Hud o, float[] p,
                             boolean fwd, boolean left, boolean back, boolean right,
                             boolean jump, boolean lmb, boolean rmb) {
        float x = p[0], y = p[1];
        // rangée 1 : avancer (centrée)
        key(ctx, tr, o, x + KEY + GAP, y, KEY, KEY, FWD.text, fwd);
        // rangée 2 : gauche / reculer / droite
        float y2 = y + KEY + GAP;
        key(ctx, tr, o, x, y2, KEY, KEY, LEFT.text, left);
        key(ctx, tr, o, x + KEY + GAP, y2, KEY, KEY, BACK.text, back);
        key(ctx, tr, o, x + 2 * (KEY + GAP), y2, KEY, KEY, RIGHT.text, right);
        // rangée 3 : clic gauche / clic droit (moitié-moitié, avec leur CPS)
        float y3 = y2 + KEY + GAP;
        float halfW = (W - GAP) / 2f;
        key(ctx, tr, o, x, y3, halfW, KEY, LMB.text, lmb);
        key(ctx, tr, o, x + halfW + GAP, y3, halfW, KEY, RMB.text, rmb);
        // rangée 4 : barre de saut, pleine largeur
        key(ctx, tr, o, x, y3 + KEY + GAP, W, KEY, JUMP.text, jump);
    }

    /** une touche : pastille navy translucide, crème pleine quand elle est enfoncée. */
    private static void key(DrawContext ctx, TextRenderer tr, HudOptions.Hud o,
                            float x, float y, float w, float h, Text label, boolean down) {
        HarborShaders.rrect(ctx, x, y, w, h, 4f,
                down ? 0xF0000000 | 0xF2E9DA : 0xA0000000 | o.rgb(NAVY));
        if (!down) HarborShaders.outline(ctx, x, y, w, h, 4f, 1f, 0x30FFFFFF);
        int tw = tr.getWidth(label);
        ctx.drawText(tr, label, (int) (x + (w - tw) / 2f), (int) (y + (h - 8) / 2f),
                down ? 0xFF000000 | INK : 0xFF000000 | CREAM, false);
    }
}
