package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.network.JobsDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * /metiers — panneau PAYSAGE jobs.png : 5 grandes cartes (une par métier)
 * avec niveau, jauge d'XP, bonus passif et prochain palier ; clic → vue
 * détail (grille des 10 paliers + meilleures sources d'XP + bouton retour).
 * Wordmark « METIERS » re-blitté EN DERNIER (pattern KitsScreen) : jamais
 * recouvert. Passes jamais entrelacées : formes → ctx.draw() → items →
 * ctx.draw() → texte.
 */
public final class JobsScreen extends Screen {

    private static final Identifier TEX_PANEL =
            Identifier.of("harbor", "textures/gui/jobs/jobs.png");
    private static final Identifier TEX_SHADOW =
            Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives (mesurées au pixel — scan alpha + couleur, ne pas ré-estimer). */
    private static final int IMG_W = 2950, IMG_H = 1960;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** zone intérieure brun-orange (#C1782E), en pixels SOURCE. */
    private static final float CARD_L = 330, CARD_R = 2555, CARD_B = 1775;
    /** le wordmark graffiti + sa banderole descendent jusqu'à y≈710 (x 960..1980)
     *  → tout le contenu vit SOUS cette ligne, et la bande 0..CONTENT_T est
     *  re-blittée en dernier. */
    private static final float CONTENT_T = 715;

    private static final String[] BONUS_NAME = {
            "Double minerai", "Sciage", "Prime de chasse", "Prise bonus", "Double récolte" };
    private static final float[] BONUS_PER_LVL = { 0.6f, 0.6f, 0.5f, 0.5f, 0.6f };
    private static final String[][] SOURCES = {
            { "Échelonium : 60 XP", "Diamant : 40 XP", "Or : 18 XP", "Fer : 12 XP", "Pierre : 2 XP" },
            { "Toute bûche : 6 XP", "Palmier adulte : bois bonus" },
            { "Boss de donjon : 400 XP", "Kraken : 300 XP", "Requin : 25 XP", "Monstre : 8-20 XP" },
            { "Harpon : 20 XP", "Canne : 15 XP", "Filet : 10 XP" },
            { "Blé/carotte mûrs : 4 XP", "Banane : 6 XP", "Canne à sucre : 2 XP", "Varech : 1 XP" } };

    private JobsDataPayload data;
    private int detail = -1;                       // -1 = vue des 5 cartes
    private long openedAt;
    private boolean opened;
    private final List<int[]> zones = new ArrayList<>();   // {x,y,x2,y2,index} ; -2 = retour

    public JobsScreen(JobsDataPayload d) {
        super(Text.literal("Métiers"));
        this.data = sane(d);
    }

    public void update(JobsDataPayload d) { JobsDataPayload s = sane(d); if (s != null) this.data = s; }

    /** BORNES : le rendu indexe 0..4 en dur — un payload d'une autre version
     *  (tableaux plus courts) crasherait render() à chaque frame. On le refuse. */
    private static JobsDataPayload sane(JobsDataPayload d) {
        if (d == null || d.level().length < 5 || d.xpIn().length < 5
                || d.xpNeed().length < 5 || d.total().length < 5) return null;
        return d;
    }

    @Override
    protected void init() {
        if (!opened) {
            opened = true;
            openedAt = Util.getMeasuringTimeMs();
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (data == null) { close(); return; }   // payload refusé par sane() : rien à dessiner
        long now = Util.getMeasuringTimeMs();
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau centré, RÈGLE PARTAGÉE RaftScreen/LotoScreen/KitsScreen ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        int ix = dx + (int) (CARD_L * s);
        int iw = (int) ((CARD_R - CARD_L) * s);
        int top = dy + (int) (CONTENT_T * s);
        int bot = dy + (int) (CARD_B * s);

        zones.clear();
        if (detail < 0) renderCards(ctx, ix, iw, top, bot, mouseX, mouseY);
        else renderDetail(ctx, ix, iw, top, bot, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « METIERS » : EN DERNIER, jamais recouvert ──
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, (int) (CONTENT_T * s),
                0, 0, IMG_W, (int) CONTENT_T, IMG_W, IMG_H);
    }

    // ═════════════════════════ vue 1 : les 5 cartes ═══════════════════════════

    private void renderCards(DrawContext ctx, int ix, int iw, int top, int bot,
                             int mouseX, int mouseY) {
        int gap = Math.max(3, iw / 90);
        int cw = (iw - 4 * gap) / 5;
        int ch = bot - top - 4;
        int cy = top + 2;

        // ── PASSE 1 : plaques + jauges (formes) ──
        for (int i = 0; i < 5; i++) {
            int cx = ix + i * (cw + gap);
            boolean hot = in(mouseX, mouseY, cx, cy, cx + cw, cy + ch);
            ctx.drawTexture(TEX_SHADOW, cx, cy, cw, ch, 0, 0,
                    SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            if (hot) HarborShaders.outline(ctx, cx, cy, cw, ch, 6, 1.3f, JobsUi.color(i));
            // jauge d'XP vers le prochain niveau
            int gx = cx + 6, gw = cw - 12, gy2 = cy + (int) (ch * 0.52f);
            HarborShaders.rrect(ctx, gx, gy2, gw, 5, 2.5f, 0xC0101418);
            float f = frac(i);
            if (f > 0f) HarborShaders.rrect(ctx, gx + 1, gy2 + 1, (gw - 2) * f, 3, 1.5f,
                    JobsUi.color(i));
            zones.add(new int[]{cx, cy, cx + cw, cy + ch, i});
        }
        ctx.draw();

        // ── PASSE 2 : icônes d'item (×1,5) ──
        for (int i = 0; i < 5; i++) {
            int cx = ix + i * (cw + gap);
            float sc = 1.5f;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(cx + cw / 2f - 8 * sc, cy + ch * 0.10f, 0);
            ctx.getMatrices().scale(sc, sc, 1f);
            ctx.drawItem(JobsUi.icon(i), 0, 0);
            ctx.getMatrices().pop();
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        for (int i = 0; i < 5; i++) {
            int cx = ix + i * (cw + gap);
            int lv = data.level()[i];
            fit(ctx, Text.literal(JobsUi.name(i)).setStyle(HarborUi.BOLD),
                    cx, cy + (int) (ch * 0.28f), cw, 10, 0xFFF2E9DA);
            fit(ctx, HarborUi.t("Niveau " + lv + (lv >= Jobs.MAX_LEVEL ? " ★" : "")),
                    cx, cy + (int) (ch * 0.40f), cw, 9, JobsUi.color(i));
            long need = data.xpNeed()[i];
            fit(ctx, HarborUi.t(need <= 0 ? "MAX" : data.xpIn()[i] + " / " + need + " XP"),
                    cx, cy + (int) (ch * 0.52f) + 8, cw, 8, 0xCCF2E9DA);
            fit(ctx, HarborUi.t(BONUS_NAME[i] + " " + pct(lv * BONUS_PER_LVL[i])),
                    cx, cy + (int) (ch * 0.70f), cw, 8, 0xFFF2B33D);
            int next = nextTier(lv);
            fit(ctx, HarborUi.t(next < 0 ? "Tous paliers acquis"
                            : "Niv " + next + " : " + tierLabel(next)),
                    cx, cy + (int) (ch * 0.82f), cw, 8, 0xB0F2E9DA);
        }
    }

    // ═════════════════════════ vue 2 : détail d'un métier ═════════════════════

    private void renderDetail(DrawContext ctx, int ix, int iw, int top, int bot,
                              int mouseX, int mouseY) {
        int j = detail;
        int lv = data.level()[j];
        int leftW = (int) (iw * 0.34f);
        int rightX = ix + leftW + 8, rightW = iw - leftW - 8;
        int ch = bot - top - 4, cy = top + 2;

        // ── PASSE 1 : formes ──
        ctx.drawTexture(TEX_SHADOW, ix, cy, leftW, ch, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        ctx.drawTexture(TEX_SHADOW, rightX, cy, rightW, ch, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);

        // bouton retour (haut-gauche de la colonne)
        int bw = 46, bh = 13;
        boolean backHot = in(mouseX, mouseY, ix + 4, cy + 4, ix + 4 + bw, cy + 4 + bh);
        HarborShaders.rrect(ctx, ix + 4, cy + 4, bw, bh, 4,
                backHot ? 0xFF2AA88C : 0xE0101418);
        zones.add(new int[]{ix + 4, cy + 4, ix + 4 + bw, cy + 4 + bh, -2});

        // jauge d'XP
        int gx = ix + 8, gw = leftW - 16, gy2 = cy + (int) (ch * 0.44f);
        HarborShaders.rrect(ctx, gx, gy2, gw, 6, 3, 0xC0101418);
        float f = frac(j);
        if (f > 0f) HarborShaders.rrect(ctx, gx + 1, gy2 + 1, (gw - 2) * f, 4, 2, JobsUi.color(j));

        // grille des paliers 2 × 5 (clipping strict de la zone)
        int cols = 2, rows = 5, pgap = 3;
        int pw = (rightW - 8 - (cols - 1) * pgap) / cols;
        int ph = (ch - 8 - (rows - 1) * pgap) / rows;
        ctx.enableScissor(rightX, cy, rightX + rightW, cy + ch);
        for (int t = 0; t < 10; t++) {
            int tier = (t + 1) * 5;
            int px = rightX + 4 + (t / rows) * (pw + pgap);
            int py = cy + 4 + (t % rows) * (ph + pgap);
            boolean done = lv >= tier;
            HarborShaders.rrect(ctx, px, py, pw, ph, 4, done ? 0xB014301E : 0xB0101418);
            HarborShaders.outline(ctx, px, py, pw, ph, 4, 1f,
                    done ? 0xFF5AE68C : 0x60F2E9DA);
        }
        ctx.disableScissor();
        ctx.draw();

        // ── PASSE 2 : grande icône ──
        float sc = 2f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(ix + leftW / 2f - 8 * sc, cy + ch * 0.08f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawItem(JobsUi.icon(j), 0, 0);
        ctx.getMatrices().pop();
        ctx.draw();

        // ── PASSE 3 : textes ──
        fit(ctx, HarborUi.t("← Retour"), ix + 4, cy + 6, bw, 9,
                backHot ? 0xFF17242A : 0xFFF2E9DA);
        fit(ctx, Text.literal(JobsUi.name(j)).setStyle(HarborUi.BOLD),
                ix, cy + (int) (ch * 0.26f), leftW, 11, 0xFFF2E9DA);
        fit(ctx, HarborUi.t("Niveau " + lv + " / " + Jobs.MAX_LEVEL),
                ix, cy + (int) (ch * 0.35f), leftW, 9, JobsUi.color(j));
        long need = data.xpNeed()[j];
        fit(ctx, HarborUi.t(need <= 0 ? "NIVEAU MAX"
                        : data.xpIn()[j] + " / " + need + " XP"),
                ix, gy2 + 9, leftW, 8, 0xCCF2E9DA);
        fit(ctx, HarborUi.t(BONUS_NAME[j] + " : " + pct(lv * BONUS_PER_LVL[j])),
                ix, cy + (int) (ch * 0.56f), leftW, 9, 0xFFF2B33D);

        // meilleures sources d'XP
        fit(ctx, Text.literal("Meilleures sources").setStyle(HarborUi.BOLD),
                ix, cy + (int) (ch * 0.66f), leftW, 8, 0xFFF2E9DA);
        String[] src = SOURCES[j];
        for (int i = 0; i < src.length && i < 5; i++)
            fit(ctx, HarborUi.t(src[i]), ix, cy + (int) (ch * 0.66f) + 10 + i * 9,
                    leftW, 8, 0xB0F2E9DA);

        // libellés des paliers
        int cols2 = 2, rows2 = 5;
        int pw2 = (rightW - 8 - pgap) / cols2;
        int ph2 = (ch - 8 - (rows2 - 1) * pgap) / rows2;
        for (int t = 0; t < 10; t++) {
            int tier = (t + 1) * 5;
            int px = rightX + 4 + (t / rows2) * (pw2 + pgap);
            int py = cy + 4 + (t % rows2) * (ph2 + pgap);
            boolean done = lv >= tier;
            fit(ctx, Text.literal((done ? "✔ " : "") + "Niveau " + tier).setStyle(HarborUi.BOLD),
                    px + 2, py + 2, pw2 - 4, 8, done ? 0xFF5AE68C : 0xFFF2E9DA);
            fit(ctx, HarborUi.t(tierLabel(tier)), px + 2, py + ph2 / 2, pw2 - 4, 8,
                    done ? 0xB05AE68C : 0xB0F2E9DA);
        }
    }

    // ═════════════════════════ helpers ════════════════════════════════════════

    private float frac(int j) {
        long need = data.xpNeed()[j];
        return need <= 0 ? 1f : MathHelper.clamp(data.xpIn()[j] / (float) need, 0f, 1f);
    }

    private static int nextTier(int lv) {
        int t = ((lv / 5) + 1) * 5;
        return t > Jobs.MAX_LEVEL ? -1 : t;
    }

    /** libellé compact d'un palier : « 500 Or + 1 clé + 8 éch. ». */
    private static String tierLabel(int tier) {
        StringBuilder sb = new StringBuilder(Jobs.goldAt(tier) + " Or");
        int k = Jobs.keysAt(tier), e = Jobs.echeloniumAt(tier);
        if (k > 0) sb.append(" + ").append(k).append(k > 1 ? " clés" : " clé");
        if (e > 0) sb.append(" + ").append(e).append(" éch.");
        if (tier == 50) sb.append(" + couronne");
        return sb.toString();
    }

    private static String pct(float p) {
        return (p == (int) p ? String.valueOf((int) p) : String.format("%.1f", p)) + " %";
    }

    private void fit(DrawContext ctx, Text label, int x, int y, int w, int h, int color) {
        float sc = Math.min(1f, (w - 6) / (float) Math.max(1, textRenderer.getWidth(label)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w / 2f, y + h / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -textRenderer.getWidth(label) / 2,
                -textRenderer.fontHeight / 2, color, false);
        ctx.getMatrices().pop();
    }

    private static boolean in(double mx, double my, int x1, int y1, int x2, int y2) {
        return mx >= x1 && mx < x2 && my >= y1 && my < y2;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (int[] z : zones) {
            if (in(mouseX, mouseY, z[0], z[1], z[2], z[3])) {
                if (z[4] == -2) { detail = -1; sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f); }
                else { detail = z[4]; sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f); }
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256 && detail >= 0) { detail = -1; return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void sfx(SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
