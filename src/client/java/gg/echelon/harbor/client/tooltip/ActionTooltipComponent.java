package gg.echelon.harbor.client.tooltip;

import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.TooltipComponent;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

import java.util.List;

/**
 * Fiche d'action visuelle rendue DANS le tooltip : panneau SDF sombre,
 * étapes numérotées, et une séquence de glyphes dessinés vectoriellement —
 * souris (bouton qui « clique »), keycaps, flèche à pointillés défilants,
 * jauge de maintien, cœurs, chevrons, icônes d'items réels.
 *
 * Implémente {@link TooltipComponent} (pipeline vanilla via
 * TooltipComponentCallback) ET expose width/height/render statiques pour
 * le tooltip custom {@code HarborTooltip} qui court-circuite ce pipeline.
 */
public final class ActionTooltipComponent implements TooltipComponent {

    // ── métriques (unités GUI : stables à toutes les échelles 1x/2x/3x) ──
    private static final int PAD = 6;        // marge interne du panneau
    private static final int HEADER_H = 11;  // ligne de titre « COMMENT L'UTILISER »
    private static final int ROW_H = 20;     // hauteur d'une étape
    private static final int GAP = 5;        // espace entre tokens

    // ── palette (DA Harbor : navy + vert logo + cyan accent) ──
    private static final int ACCENT = 0xFF7CDFFF;   // cyan action
    private static final int GREEN = 0xFF5AE68C;    // vert logo
    private static final int DIM = 0xFF8FA89A;      // libellés
    private static final int GLYPH = 0xFFCFF5DC;    // traits des glyphes
    private static final int HEART = 0xFFE66060;    // cœurs de dégâts

    private final TooltipActions.Fiche fiche;

    public ActionTooltipComponent(TooltipActions.Fiche fiche) { this.fiche = fiche; }

    // ── contrat TooltipComponent (pipeline vanilla) ──────────────────

    @Override
    public int getHeight() { return height(fiche) + 3; }

    @Override
    public int getWidth(TextRenderer tr) { return width(tr, fiche); }

    @Override
    public void drawItems(TextRenderer tr, int x, int y, DrawContext ctx) {
        render(ctx, tr, x, y + 3, width(tr, fiche), fiche);
    }

    // ── mesures ───────────────────────────────────────────────────────

    /** hauteur totale du panneau de fiche. */
    public static int height(TooltipActions.Fiche fiche) {
        return PAD + HEADER_H + fiche.etapes().size() * ROW_H + PAD - 2;
    }

    /** largeur minimale requise par la fiche. */
    public static int width(TextRenderer tr, TooltipActions.Fiche fiche) {
        int w = tr.getWidth(header()) + 14;
        boolean multi = fiche.etapes().size() > 1;
        for (TooltipActions.Etape e : fiche.etapes()) {
            int rw = PAD + (multi ? 13 : 0);   // badge numéro si plusieurs étapes
            for (TooltipActions.Token t : e.tokens()) rw += tokenWidth(tr, t) + GAP;
            rw += 2 + tr.getWidth(label(e)) + PAD;
            w = Math.max(w, rw);
        }
        return w + PAD;
    }

    // ── rendu ─────────────────────────────────────────────────────────

    /** dessine la fiche à (x,y) sur w px de large (appelé par HarborTooltip). */
    public static void render(DrawContext ctx, TextRenderer tr, int x, int y, int w,
                              TooltipActions.Fiche fiche) {
        int h = height(fiche);
        long ms = Util.getMeasuringTimeMs();

        // panneau encastré : fond plus sombre + liseré discret + reflet haut
        HarborShaders.rrect(ctx, x, y, w, h, 5, 0x8C081015, 0, 0, 0.05f);
        HarborShaders.outline(ctx, x, y, w, h, 5, 1f, 0x28FFFFFF);
        HarborShaders.rrect(ctx, x + 3, y + 1.4f, w - 7, 1.6f, 0.8f, 0x14FFFFFF);

        // titre de section
        Text head = header();
        ctx.drawText(tr, head, x + PAD, y + PAD - 1, DIM, false);

        boolean multi = fiche.etapes().size() > 1;
        int cy = y + PAD + HEADER_H - 2;
        int num = 1;
        for (TooltipActions.Etape e : fiche.etapes()) {
            int cx = x + PAD;
            int mid = cy + ROW_H / 2 - 1;   // axe vertical de la ligne

            if (multi) {   // pastille numérotée
                HarborShaders.rrect(ctx, cx, mid - 4.5f, 9, 9, 4.5f, 0x50142A20);
                HarborShaders.outline(ctx, cx, mid - 4.5f, 9, 9, 4.5f, 1f, 0x785AE68C);
                Text n = HarborUi.t(String.valueOf(num));
                ctx.drawText(tr, n, cx + 5 - tr.getWidth(n) / 2, mid - 3, GREEN, false);
                cx += 13;
            }

            for (TooltipActions.Token t : e.tokens()) {
                drawToken(ctx, tr, t, cx, mid, ms);
                cx += tokenWidth(tr, t) + GAP;
            }

            // libellé court après la séquence
            ctx.drawText(tr, label(e), cx + 2, mid - 3, DIM, false);

            cy += ROW_H;
            num++;
        }
    }

    // ── tokens ────────────────────────────────────────────────────────

    private static int tokenWidth(TextRenderer tr, TooltipActions.Token t) {
        return switch (t.kind()) {
            case ITEM -> 16;
            case MOUSE_LEFT, MOUSE_RIGHT, MOUSE_HOLD_RIGHT, WHEEL -> 11;
            case KEY -> tr.getWidth(HarborUi.t(t.arg())) + 8;
            case ARROW -> 18;
            case PLUS -> 7;
            case TEXT -> tr.getWidth(Text.translatable(t.arg()).setStyle(HarborUi.FONT));
            case HEARTS -> t.n() * 9 - 2;
            case CHEVRONS -> 11;
            case GAUGE -> 24;
            case SLOTS -> 24;
        };
    }

    /** dessine un token, centré verticalement sur {@code mid}. */
    private static void drawToken(DrawContext ctx, TextRenderer tr, TooltipActions.Token t,
                                  int x, int mid, long ms) {
        switch (t.kind()) {
            case ITEM -> {
                // léger halo pulsé derrière l'item (le « résultat » qui apparaît)
                float pulse = 0.5f + 0.5f * MathHelper.sin(ms / 480f);
                int glow = ((int) (0x22 + 0x22 * pulse) << 24) | (ACCENT & 0xFFFFFF);
                HarborShaders.rrect(ctx, x - 1, mid - 9, 18, 18, 5, glow, 2.5f, 0);
                ctx.drawItem(t.stack(), x, mid - 8);
            }
            case MOUSE_LEFT -> mouse(ctx, x, mid, ms, 0, false);
            case MOUSE_RIGHT -> mouse(ctx, x, mid, ms, 1, false);
            case MOUSE_HOLD_RIGHT -> mouse(ctx, x, mid, ms, 1, true);
            case WHEEL -> mouse(ctx, x, mid, ms, 2, false);
            case KEY -> keycap(ctx, tr, t.arg(), x, mid);
            case ARROW -> arrow(ctx, x, mid, ms);
            case PLUS -> {
                ctx.fill(x + 1, mid - 1, x + 6, mid + 1, GLYPH);
                ctx.fill(x + 2, mid - 3, x + 4, mid + 2, GLYPH);
            }
            case TEXT -> ctx.drawText(tr, Text.translatable(t.arg()).setStyle(HarborUi.FONT),
                    x, mid - 3, GREEN, false);
            case HEARTS -> {
                for (int i = 0; i < t.n(); i++) heart(ctx, x + i * 9, mid - 3);
            }
            case CHEVRONS -> chevrons(ctx, x, mid, t.n(), ms);
            case GAUGE -> gauge(ctx, x, mid, ms);
            case SLOTS -> slots(ctx, x, mid);
        }
    }

    // ── glyphes vectoriels ────────────────────────────────────────────

    /** souris 11×15 : corps arrondi, séparations, bouton actif surligné.
     *  button : 0 = gauche, 1 = droit, 2 = molette. hold = allumé en continu,
     *  sinon le bouton « clique » (alterne toutes les ~600 ms). */
    private static void mouse(DrawContext ctx, int x, int mid, long ms, int button, boolean hold) {
        float y = mid - 7.5f;
        boolean on = hold || (ms / 600) % 2 == 0;
        int lit = on ? ACCENT : 0x507CDFFF;

        // corps + contour
        HarborShaders.rrect(ctx, x, y, 11, 15, 5, 0xD20D161E, 0, 0, 0.05f);
        // bouton actif : demi-capsule supérieure gauche/droite, ou molette
        if (button == 0) HarborShaders.rrect(ctx, x + 1f, y + 1f, 4.2f, 6f, 2.2f, lit);
        if (button == 1) HarborShaders.rrect(ctx, x + 5.8f, y + 1f, 4.2f, 6f, 2.2f, lit);
        if (button == 2) HarborShaders.rrect(ctx, x + 4.4f, y + 2f, 2.2f, 5f, 1.1f, lit);
        HarborShaders.outline(ctx, x, y, 11, 15, 5, 1.1f, on ? 0xB47CDFFF : 0x50FFFFFF);
        // séparation des boutons (ligne médiane haute)
        if (button != 2) ctx.fill(x + 5, (int) y + 1, x + 6, (int) y + 7, 0x50FFFFFF);
    }

    /** keycap : petite touche clavier avec label. */
    private static void keycap(DrawContext ctx, TextRenderer tr, String label, int x, int mid) {
        int w = tr.getWidth(HarborUi.t(label)) + 8;
        float y = mid - 6f;
        HarborShaders.rrect(ctx, x, y, w, 12, 3, 0xD2101B24, 0, 0, 0.05f);
        HarborShaders.outline(ctx, x, y, w, 12, 3, 1.1f, 0x64FFFFFF);
        HarborShaders.rrect(ctx, x + 2, y + 1.2f, w - 4, 1.4f, 0.7f, 0x1EFFFFFF);   // reflet
        ctx.drawText(tr, HarborUi.t(label), x + 4, mid - 3, GLYPH, false);
    }

    /** flèche → : pointillés qui défilent + tête, pulsation d'alpha subtile. */
    private static void arrow(DrawContext ctx, int x, int mid, long ms) {
        float pulse = 0.75f + 0.25f * MathHelper.sin(ms / 400f);
        int col = ((int) (0xE6 * pulse) << 24) | (ACCENT & 0xFFFFFF);
        int off = (int) ((ms / 90) % 5);   // défilement des tirets
        for (int i = 0; i < 3; i++) {
            int dx = x + ((i * 5 + off) % 13);
            ctx.fill(dx, mid - 1, dx + 3, mid + 1, col);
        }
        // tête de flèche (triangle pixel)
        ctx.fill(x + 13, mid - 3, x + 14, mid + 3, col);
        ctx.fill(x + 14, mid - 2, x + 15, mid + 2, col);
        ctx.fill(x + 15, mid - 1, x + 16, mid + 1, col);
    }

    /** cœur pixel 7×6 (dégâts). */
    private static void heart(DrawContext ctx, int x, int y) {
        ctx.fill(x + 1, y, x + 3, y + 1, HEART);
        ctx.fill(x + 4, y, x + 6, y + 1, HEART);
        ctx.fill(x, y + 1, x + 7, y + 3, HEART);
        ctx.fill(x + 1, y + 3, x + 6, y + 4, HEART);
        ctx.fill(x + 2, y + 4, x + 5, y + 5, HEART);
        ctx.fill(x + 3, y + 5, x + 4, y + 6, HEART);
        ctx.fill(x + 2, y + 1, x + 3, y + 2, 0x64FFFFFF);   // reflet
    }

    /** chevrons ↑ empilés (n = vitesse) qui s'allument en vague montante. */
    private static void chevrons(DrawContext ctx, int x, int mid, int n, long ms) {
        int active = (int) ((ms / 300) % (n + 1));   // vague : 0..n
        int top = mid - (n * 5) / 2 - 2;
        for (int i = 0; i < n; i++) {
            // les chevrons du bas s'allument en premier (impression de montée)
            boolean on = (n - 1 - i) < active;
            int col = on ? ACCENT : 0x507CDFFF;
            int y = top + i * 5;
            var m = ctx.getMatrices();
            m.push();
            m.translate(x + 5.5f, y + 2.5f, 0);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-45));
            HarborShaders.rrect(ctx, -4.4f, -0.7f, 5f, 1.5f, 0.7f, col);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(90));
            HarborShaders.rrect(ctx, -0.6f, -0.7f, 5f, 1.5f, 0.7f, col);
            m.pop();
        }
    }

    /** jauge de maintien : se remplit en boucle puis flashe une fois pleine. */
    private static void gauge(DrawContext ctx, int x, int mid, long ms) {
        float t = (ms % 1600) / 1600f;
        float pct = Math.min(1f, t / 0.8f);   // remplit sur 80 % du cycle, plein ensuite
        float y = mid - 2.5f;
        HarborShaders.rrect(ctx, x, y, 24, 5, 2.5f, 0xB40A1218);
        HarborShaders.outline(ctx, x, y, 24, 5, 2.5f, 1f, 0x3CFFFFFF);
        if (pct > 0.02f) {
            int col = pct >= 1f && (ms / 130) % 2 == 0 ? 0xFFB4F0FF : ACCENT;   // flash plein
            HarborShaders.rrect(ctx, x + 1, y + 1, (24 - 2) * pct, 3, 1.5f, col);
        }
    }

    /** mini-grille de slots (un « inventaire » stylisé). */
    private static void slots(DrawContext ctx, int x, int mid) {
        float y = mid - 6.5f;
        HarborShaders.rrect(ctx, x, y, 24, 13, 3, 0xB40D161E);
        HarborShaders.outline(ctx, x, y, 24, 13, 3, 1f, 0x50FFFFFF);
        for (int r = 0; r < 2; r++) {
            for (int c = 0; c < 3; c++) {
                HarborShaders.rrect(ctx, x + 3 + c * 7, y + 2.4f + r * 5, 4.6f, 3.6f, 1f, 0x3CCFF5DC);
            }
        }
    }

    private static Text header() {
        return Text.translatable("harbor.fiche.title").setStyle(HarborUi.FONT);
    }

    private static Text label(TooltipActions.Etape e) {
        return Text.translatable(e.labelKey()).setStyle(HarborUi.FONT);
    }
}
