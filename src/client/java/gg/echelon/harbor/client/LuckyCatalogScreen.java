package gg.echelon.harbor.client;

import gg.echelon.harbor.game.JobLucky;
import gg.echelon.harbor.game.Jobs;
import gg.echelon.harbor.game.LuckyDrift;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * LE CATALOGUE DES LUCKY BLOCKS — ce qu'on PEUT avoir, avant de frapper.
 *
 * <h2>Ce que cet écran n'est pas</h2>
 * Il ne tire rien et ne révèle rien. Il liste les issues possibles ; il ne sait
 * même pas qu'un tirage est peut-être en cours — aucun spoiler n'est
 * structurellement possible, l'index tiré ne lui est jamais transmis
 * ({@code LuckyCatalogPayload} ne contient que des poids).
 *
 * <h2>SIX onglets, une seule liste</h2>
 * L'écran était mono-table (le lucky block doré). Il accueille désormais aussi
 * les <b>5 tables de métier</b> ({@link JobLucky}) : un onglet par table dans la
 * bande dorée du pied de page, et {@link #buildRows()} reconstruit les lignes à
 * chaque changement. Rien d'autre n'a bougé — même cadre, même liste, même
 * calcul de cotes.
 *
 * <h2>Les pourcentages ne sont JAMAIS écrits à la main</h2>
 * Ils sont calculés à l'ouverture à partir des poids : {@code 100 × poids /
 * somme}. Les poids viennent du SERVEUR ({@code LuckyCatalogPayload}) ; les
 * tables locales de {@link LuckyDrift} / {@link JobLucky} ne servent que de
 * secours (solo, ou bouton du {@link LuckySlotScreen} qui n'a pas encore reçu de
 * paquet). Un rééquilibrage serveur se voit donc immédiatement, sans retoucher
 * une seule ligne de cet écran.
 *
 * <h2>Coordonnées (MESURÉES dans luckyblock.png, pas devinées)</h2>
 * <pre>
 *   canvas        2950 x 1960
 *   cadre         x 521..2388   y 424..1666   (contour #4A2E1B, 20 px)
 *   panneau brun  x 729..2154   y 604..1521   (#A65E24 — le fond de liste)
 *   bande dorée   y 1522..1612  (#FEB545 — pied de page / bouton + onglets)
 *   wordmark      x 963..1990   y 268..667    → boîte blittée 960,268 1030x412
 * </pre>
 * Le graffiti « LUCKYBLOCK » déborde au-dessus du cadre ET mord sur le haut du
 * panneau brun (jusqu'à y=667) : il est donc <b>re-blitté EN DERNIER</b>, après
 * tout le contenu. Le contenu commence à y=700 pour ne rien lui donner à
 * recouvrir de toute façon.
 */
public class LuckyCatalogScreen extends Screen {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/gui/luckyblock/luckyblock.png");

    // ── géométrie relevée au pixel dans le PNG ──
    private static final int IMG_W = 2950, IMG_H = 1960;
    private static final int WM_X = 960, WM_Y = 268, WM_W = 1030, WM_H = 412;
    private static final int CX0 = 745, CX1 = 2138;      // marges intérieures du panneau
    private static final int CTOP = 700, CBOT = 1500;    // 700 : sous le wordmark (667)
    private static final int BTN_X = 600, BTN_Y = 1530, BTN_W = 330, BTN_H = 66;
    /** bande d'onglets, à droite du bouton Fermer, dans la même bande dorée. */
    private static final int TAB_X = 980, TAB_W = 230, TAB_GAP = 6;

    // ── palette : celle de l'asset, plus les codes de catégorie ──
    private static final int PANEL_BG = 0xEE24140A;
    private static final int ROW_ALT = 0x2AFFD492;
    private static final int ROW_HOVER = 0x38FFD492;
    private static final int CREAM = 0xFFF5E6CC;
    private static final int DIM = 0xFFB99C79;
    private static final int GOLD = 0xFFFFC94D;
    private static final int INK = 0xFF4A2E1B;
    private static final int C_GOOD = 0xFF7FE0A0;
    private static final int C_BAD = 0xFFF2705A;
    private static final int C_TROLL = 0xFFBFB29C;

    /** même palette de métier que {@link LuckySlotScreen} — un seul thème. */
    private static final int[] JOB_ACCENT = {
            0xFF8FD3FF, 0xFF8FE38F, 0xFFE28A5A, 0xFF57C7D9, 0xFFFFC94D,
    };

    /** libellés des onglets : 0 = table dorée, 1-5 = métiers. */
    private static final String[] TABS = {
            "Classique", "Mineur", "Bûcheron", "Chasseur", "Pêcheur", "Agriculteur",
    };

    /**
     * DERNIERS POIDS REÇUS DU SERVEUR. Le bouton du {@link LuckySlotScreen}
     * ouvre le catalogue sans aller-retour réseau : il réutilise ces copies, et
     * à défaut les tables locales. Jamais de pourcentage inventé, dans les deux cas.
     */
    private static int[] cachedWeights;
    private static int[] cachedJobWeights;

    /** une ligne PRÉ-CALCULÉE : zéro allocation pendant le rendu. */
    private static final class Row {
        final boolean header;
        final Text left, right, desc;
        final int accent;
        final ItemStack icon;
        Row(boolean header, Text left, Text right, Text desc, int accent, ItemStack icon) {
            this.header = header; this.left = left; this.right = right;
            this.desc = desc; this.accent = accent; this.icon = icon;
        }
    }

    private final int[] weights;      // table dorée
    private final int[] jobWeights;   // table de métier (une seule, partagée par les 5)
    private final Text closeLabel;
    private final Text[] tabLabels;

    private int tab;
    private Row[] rows;
    private Text summary, hint;
    private float scroll, maxScroll;
    /** rectangles d'onglets recalculés à chaque rendu — zéro allocation. */
    private final int[] tabX = new int[TABS.length];
    private int tabY, tabW, tabH;

    public LuckyCatalogScreen(int[] weights, int[] jobWeights, byte tab) {
        super(Text.literal("Catalogue du Lucky Block"));

        this.weights = sane(weights, LuckyDrift.COUNT, LuckyDrift.weightsCopy());
        this.jobWeights = sane(jobWeights, JobLucky.COUNT, JobLucky.weightsCopy());
        if (weights != null && weights.length == LuckyDrift.COUNT)
            cachedWeights = this.weights.clone();
        if (jobWeights != null && jobWeights.length == JobLucky.COUNT)
            cachedJobWeights = this.jobWeights.clone();

        this.tab = (tab >= 0 && tab < TABS.length) ? tab : 0;
        this.closeLabel = HarborUi.t("Fermer");
        this.tabLabels = new Text[TABS.length];
        for (int i = 0; i < TABS.length; i++) tabLabels[i] = HarborUi.t(TABS[i]);

        buildRows();
    }

    /** une table reçue du réseau ne remplace la table locale que si elle colle. */
    private static int[] sane(int[] got, int expected, int[] fallback) {
        return (got != null && got.length == expected) ? got.clone() : fallback;
    }

    // ════════════════════════ CONSTRUCTION DES LIGNES ══════════════════════

    /** reconstruit la liste pour l'onglet courant. Appelé au clic d'onglet. */
    private void buildRows() {
        boolean job = tab > 0;
        int n = job ? JobLucky.COUNT : LuckyDrift.COUNT;
        int[] w = job ? jobWeights : weights;
        Jobs.Job j = job ? Jobs.Job.values()[tab - 1] : null;

        long total = 0;
        for (int x : w) total += Math.max(0, x);
        if (total <= 0) total = 1;                       // jamais de division par zéro

        String[] catName = job
                ? new String[]{"JACKPOT", "MÉTIER", "RICHESSE", "CLIN D'ŒIL"}
                : new String[]{"BONNES", "MAUVAISES", "TROLL"};
        int accent = job ? JOB_ACCENT[tab - 1] : C_GOOD;
        int[] catColor = job
                ? new int[]{GOLD, accent, 0xFFFFD492, C_TROLL}
                : new int[]{C_GOOD, C_BAD, C_TROLL};

        long[] catW = new long[catName.length];
        for (int i = 0; i < n; i++) catW[cat(job, i)] += Math.max(0, w[i]);

        this.summary = HarborUi.bold(HarborUi.t(job
                ? pct(catW[0], total) + " jackpot  ·  " + pct(catW[1], total) + " métier  ·  "
                        + pct(catW[2], total) + " richesse  ·  " + pct(catW[3], total) + " clin d'œil"
                : pct(catW[0], total) + " bonnes  ·  " + pct(catW[1], total) + " mauvaises  ·  "
                        + pct(catW[2], total) + " troll"));
        this.hint = HarborUi.t(job
                ? n + " issues  ·  1 bloc par niveau de " + Jobs.displayName(j)
                : n + " issues  ·  tirage à la CASSE du bloc");

        // ── regroupement par catégorie, plus probable en premier ──
        java.util.List<Row> list = new java.util.ArrayList<>(n + catName.length);
        for (int c = 0; c < catName.length; c++) {
            list.add(new Row(true,
                    HarborUi.bold(HarborUi.t(catName[c])),
                    HarborUi.bold(HarborUi.t(pct(catW[c], total))),
                    null, catColor[c], null));

            for (int o : order(w, c, n, job)) {
                list.add(new Row(false,
                        HarborUi.t(job ? JobLucky.NAMES[tab - 1][o] : LuckyDrift.NAMES[o]),
                        HarborUi.t(pct(Math.max(0, w[o]), total)),
                        HarborUi.t(job ? JobLucky.DESCS[tab - 1][o] : LuckyDrift.DESCS[o]),
                        catColor[c],
                        new ItemStack(job ? JobLucky.icon(j, o) : LuckyDrift.icon(o))));
            }
        }
        this.rows = list.toArray(new Row[0]);
        this.scroll = 0;
    }

    private static int cat(boolean job, int outcome) {
        return job ? JobLucky.category(outcome) : LuckyDrift.category(outcome);
    }

    /** indices d'une catégorie, triés du plus probable au moins probable. */
    private static Integer[] order(int[] w, int c, int n, boolean job) {
        java.util.List<Integer> l = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) if (cat(job, i) == c) l.add(i);
        l.sort((a, b) -> {
            int d = Integer.compare(Math.max(0, w[b]), Math.max(0, w[a]));
            return d != 0 ? d : Integer.compare(a, b);
        });
        return l.toArray(new Integer[0]);
    }

    /** « 12,5 % » — une seule décimale, calculée, jamais recopiée. */
    private static String pct(long weight, long total) {
        return String.format(java.util.Locale.FRANCE, "%.1f %%", 100.0 * weight / total);
    }

    /** poids connus côté client : ceux du serveur si on en a reçu, sinon la table locale. */
    public static int[] knownWeights() {
        return cachedWeights != null ? cachedWeights.clone() : LuckyDrift.weightsCopy();
    }

    public static int[] knownJobWeights() {
        return cachedJobWeights != null ? cachedJobWeights.clone() : JobLucky.weightsCopy();
    }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    // ═══════════════════════════════ RENDU ═════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, 0xC0000000);

        float s = scale();
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (height - dh) / 2;

        // ═══ PASSE 1 — le cadre ═══
        ctx.drawTexture(TEX, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        ctx.draw();

        int fh = textRenderer.fontHeight;
        int px0 = dx + (int) (CX0 * s), px1 = dx + (int) (CX1 * s);
        int top = dy + (int) (CTOP * s), bot = dy + (int) (CBOT * s);
        int listTop = top + fh + 7;
        if (px1 - px0 < 40 || bot - listTop < fh) return;   // fenêtre minuscule : on s'abstient

        int rowH = 2 * fh + 9;
        int headH = fh + 8;

        // ═══ PASSE 2 — fond de liste assombri (le brun de l'asset reste visible autour) ═══
        HarborShaders.rrect(ctx, px0 - 8, top - 8, (px1 - px0) + 16, (bot - top) + 16, 6, PANEL_BG);
        ctx.draw();

        // ═══ PASSE 3 — en-tête : totaux par catégorie à gauche, nature de la table à droite ═══
        ctx.drawText(textRenderer, summary, px0, top, GOLD, false);
        ctx.drawText(textRenderer, hint, px1 - textRenderer.getWidth(hint), top, DIM, false);

        // ── hauteur totale, borne du défilement ──
        int totalH = 0;
        for (Row r : rows) totalH += r.header ? headH : rowH;
        maxScroll = Math.max(0, totalH - (bot - listTop));
        scroll = MathHelper.clamp(scroll, 0, maxScroll);

        // ═══ PASSE 4 — la liste, découpée au scissor ═══
        ctx.enableScissor(px0 - 6, listTop, px1 + 6, bot);

        // 4a : fonds de lignes
        int y = listTop - (int) scroll;
        int hoverIdx = -1;
        for (int i = 0; i < rows.length; i++) {
            Row r = rows[i];
            int h = r.header ? headH : rowH;
            if (y + h >= listTop && y <= bot) {
                if (r.header) {
                    HarborShaders.rrect(ctx, px0 - 4, y + 1, px1 - px0 + 8, h - 2, 3,
                            (r.accent & 0x00FFFFFF) | 0x33000000);
                } else {
                    boolean hover = mouseX >= px0 - 4 && mouseX <= px1 + 4
                            && mouseY >= y && mouseY < y + h && mouseY >= listTop && mouseY < bot;
                    if (hover) hoverIdx = i;
                    if (hover || (i & 1) == 0)
                        HarborShaders.rrect(ctx, px0 - 4, y + 1, px1 - px0 + 8, h - 2, 3,
                                hover ? ROW_HOVER : ROW_ALT);
                    // liseré de catégorie à gauche
                    HarborShaders.rrect(ctx, px0 - 4, y + 2, 2, h - 4, 1, r.accent);
                }
            }
            y += h;
        }
        ctx.draw();

        // 4b : les icônes d'issue
        y = listTop - (int) scroll;
        for (Row r : rows) {
            int h = r.header ? headH : rowH;
            if (r.icon != null && y + h >= listTop && y <= bot)
                ctx.drawItem(r.icon, px0 + 4, y + (h - 16) / 2);
            y += h;
        }
        ctx.draw();

        // 4c : les textes
        y = listTop - (int) scroll;
        for (int i = 0; i < rows.length; i++) {
            Row r = rows[i];
            int h = r.header ? headH : rowH;
            if (y + h >= listTop && y <= bot) {
                if (r.header) {
                    ctx.drawText(textRenderer, r.left, px0 + 4, y + 4, r.accent, false);
                    ctx.drawText(textRenderer, r.right,
                            px1 - textRenderer.getWidth(r.right), y + 4, r.accent, false);
                } else {
                    int tx = px0 + 24;
                    ctx.drawText(textRenderer, r.left, tx, y + 4, CREAM, false);
                    ctx.drawText(textRenderer, r.right,
                            px1 - textRenderer.getWidth(r.right), y + 4, r.accent, false);
                    ctx.drawText(textRenderer, r.desc, tx, y + 4 + fh + 2,
                            i == hoverIdx ? CREAM : DIM, false);
                }
            }
            y += h;
        }
        ctx.disableScissor();
        ctx.draw();

        // ═══ PASSE 5 — barre de défilement ═══
        if (maxScroll > 0) {
            int trackH = bot - listTop;
            int thumbH = Math.max(12, (int) (trackH * (float) trackH / (trackH + maxScroll)));
            int ty = listTop + (int) ((trackH - thumbH) * (scroll / maxScroll));
            HarborShaders.rrect(ctx, px1 + 2, listTop, 3, trackH, 1.5f, 0x33FFD492);
            HarborShaders.rrect(ctx, px1 + 2, ty, 3, thumbH, 1.5f, GOLD);
            ctx.draw();
        }

        // ═══ PASSE 6 — pied de page : bouton Fermer + les 6 onglets ═══
        int bx = dx + (int) (BTN_X * s), by = dy + (int) (BTN_Y * s);
        int bw = (int) (BTN_W * s), bh = Math.max(12, (int) (BTN_H * s));
        boolean bHover = mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + bh;
        HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f, bHover ? 0xFF6A4326 : INK);

        layoutTabs(s, dx, dy);
        for (int i = 0; i < TABS.length; i++) {
            boolean on = i == tab;
            boolean hv = mouseX >= tabX[i] && mouseX <= tabX[i] + tabW
                    && mouseY >= tabY && mouseY <= tabY + tabH;
            int fill = on ? (0xFF000000 | (tabAccent(i) & 0xFFFFFF))
                    : hv ? 0xFF6A4326 : 0xCC4A2E1B;
            HarborShaders.rrect(ctx, tabX[i], tabY, tabW, tabH, tabH / 2f, fill);
        }
        ctx.draw();

        ctx.drawText(textRenderer, closeLabel, bx + bw / 2 - textRenderer.getWidth(closeLabel) / 2,
                by + (bh - fh) / 2, GOLD, false);
        for (int i = 0; i < TABS.length; i++) {
            Text lb = tabLabels[i];
            ctx.drawText(textRenderer, lb, tabX[i] + tabW / 2 - textRenderer.getWidth(lb) / 2,
                    tabY + (tabH - fh) / 2, i == tab ? INK : 0xFFFFD492, false);
        }
        ctx.draw();

        // ═══ PASSE 7 — LE WORDMARK, RE-BLITTÉ EN DERNIER ═══
        // règle maison : le graffiti déborde du cadre, il passe TOUJOURS après
        // le contenu, sinon la liste lui monte dessus.
        int wx = dx + (int) (WM_X * s), wy = dy + (int) (WM_Y * s);
        int ww = (int) (WM_W * s), wh = (int) (WM_H * s);
        ctx.drawTexture(TEX, wx, wy, ww, wh, WM_X, WM_Y, WM_W, WM_H, IMG_W, IMG_H);
        ctx.draw();
    }

    /** règle d'échelle PARTAGÉE de tous les écrans du mod. */
    private float scale() {
        return Math.min(0.94f * height / IMG_H, 0.92f * width / IMG_W);
    }

    /** rectangles des onglets — recalculés en place, zéro allocation. */
    private void layoutTabs(float s, int dx, int dy) {
        tabY = dy + (int) (BTN_Y * s);
        tabH = Math.max(10, (int) (BTN_H * s));
        tabW = Math.max(8, (int) ((TAB_W - TAB_GAP) * s));
        for (int i = 0; i < TABS.length; i++)
            tabX[i] = dx + (int) ((TAB_X + i * TAB_W) * s);
    }

    private static int tabAccent(int i) { return i == 0 ? GOLD : JOB_ACCENT[i - 1]; }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        scroll = MathHelper.clamp(scroll - (float) vAmount * 18f, 0, maxScroll);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        float s = scale();
        int dx = (width - (int) (IMG_W * s)) / 2, dy = (height - (int) (IMG_H * s)) / 2;

        // ── onglets ──
        layoutTabs(s, dx, dy);
        for (int i = 0; i < TABS.length; i++) {
            if (mx < tabX[i] || mx > tabX[i] + tabW || my < tabY || my > tabY + tabH) continue;
            if (i != tab) {
                tab = i;
                buildRows();
                click(1.1f);
            }
            return true;
        }

        // ── bouton Fermer ──
        int bx = dx + (int) (BTN_X * s), by = dy + (int) (BTN_Y * s);
        int bw = (int) (BTN_W * s), bh = Math.max(12, (int) (BTN_H * s));
        if (mx >= bx && mx <= bx + bw && my >= by && my <= by + bh) {
            click(1.4f);
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void click(float pitch) {
        if (client != null && client.player != null)
            client.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, pitch);
    }
}
