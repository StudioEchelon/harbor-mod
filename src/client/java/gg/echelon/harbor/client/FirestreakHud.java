package gg.echelon.harbor.client;

import gg.echelon.harbor.network.FirestreakDataPayload;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/**
 * HUD FIRESTREAK — la barre fournie par la direction artistique (flamme +
 * cuve rouge à contour brun), remplie selon l'avancement dans le cycle de
 * 9 jours, avec le numéro du jour posé DANS la cuve.
 *
 * <p>L'asset fait loi : on ne le repeint pas en noir translucide comme les
 * autres HUD unifiés, et on n'ajoute AUCUN ornement autour — juste le texte,
 * en encre sombre pour rester lisible sur le rouge.</p>
 *
 * <p>Ne concerne QUE la série de connexions. La série de VOTES est un autre
 * système, avec son propre écran.</p>
 *
 * <p>Zéro allocation par frame : le libellé « 3/9 » n'est refabriqué qu'à la
 * réception d'un payload.</p>
 */
public final class FirestreakHud {

    /** largeur destination de l'IMAGE ENTIÈRE (marges transparentes comprises). */
    private static final int HUD_W = 150;
    /** position dans le repère par défaut du HUD (ancre haut-gauche). */
    private static final int HUD_X = 2, HUD_Y = 2;

    /** encre sombre : le texte est posé sur le rouge vif de la cuve. */
    private static final int INK = 0xFF3A1410;

    private static FirestreakDataPayload data;
    private static Text label = Text.empty();

    private FirestreakHud() {}

    /** accroche le HUD au pipeline de rendu. Le payload, lui, est reçu dans
     *  {@code HarborClient} (comme tous les écrans) et renvoyé à {@link #accept}. */
    public static void init() {
        ClientPerf.hud("firestreak", (ctx, tick) -> render(ctx));
    }

    /** dernier état reçu du serveur (partagé avec l'écran). */
    public static FirestreakDataPayload data() { return data; }

    /** appelé à la réception du payload — SEUL endroit où l'on alloue du texte. */
    public static void accept(FirestreakDataPayload p) {
        data = p;
        label = HarborUi.t(p.cycleDay() + "/" + FirestreakScreen.cycleLen(p));
    }

    /** aperçu pour l'éditeur de HUD. */
    public static float[] renderPreview(DrawContext ctx) {
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        HudAnchors.push(ctx, HudOptions.firestreak);
        int h = draw(ctx, 5f / 9f, HarborUi.t("5/9"), 1f);
        HudAnchors.pop(ctx);
        return HudAnchors.mapBox(HudOptions.firestreak, sw, sh, HUD_X, HUD_Y, HUD_W, h);
    }

    private static int draw(DrawContext ctx, float frac, Text lbl, float alpha) {
        int h = FirestreakBar.draw(ctx, HUD_X, HUD_Y, HUD_W, frac, alpha);
        if (h <= 0) return 0;   // texture absente : on n'affiche rien, jamais de blanc
        ctx.draw();

        // « 3/9 » calé dans la cuve, un peu à droite de la flamme
        var tr = MinecraftClient.getInstance().textRenderer;
        int tx = Math.round(FirestreakBar.sx(HUD_X, HUD_W, FirestreakBar.FILL_U0)) + 4;
        int ty = Math.round(FirestreakBar.innerCenterY(HUD_Y, HUD_W) - tr.fontHeight / 2f);
        ctx.drawText(tr, lbl, tx, ty, INK, false);
        return h;
    }

    private static void render(DrawContext ctx) {
        if (!HudOptions.firestreak.visible || data == null) return;
        if (data.streak() <= 0) return;              // pas de série → pas de HUD
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;

        int len = FirestreakScreen.cycleLen(data);
        float frac = len <= 0 ? 0f : data.cycleDay() / (float) len;

        HudAnchors.push(ctx, HudOptions.firestreak);
        draw(ctx, frac, label, 1f);
        HudAnchors.pop(ctx);
    }
}
