package gg.echelon.harbor.client;

import gg.echelon.harbor.network.LeaderboardsDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * CLASSEMENTS (Phase 5) — cadre métal {@link MachineSkin} (aucun dossier
 * « classements » dédié dans {@code HarborAsset/} : le cadre générique des
 * machines/CoinZ, pas le timbre), en LECTURE SEULE. Les 6 tableaux (PROGRESSION
 * en tête, puis richesse, prestige, echelonium, donjons, réputation) en grille de
 * cartes, icône + top 3 par carte avec médailles or/argent/bronze.
 *
 * <p>Tableau PROGRESSION : détail du score au survol (tooltip = décomposition
 * par source, envoyée formatée par le serveur), ligne « TOI » surlignée si dans
 * le top, et rang épinglé en tête d'écran sinon (pattern {@link CoinzScreen}).
 * Zéro allocation par frame : tout le texte est préparé au changement de
 * payload / de layout, le rendu ne fait que dessiner.</p>
 */
public class LeaderboardsScreen extends Screen {

    private static final int W = 560, H = 316;

    /** titres (ordre fixe = ordre serveur) + accent DA par tableau. */
    private static final String[] TITLE_KEY = {
            "harbor.ui.board.progress",
            "harbor.ui.board.coinz", "harbor.ui.board.prestige", "harbor.ui.board.echelonium",
            "harbor.ui.board.dungeons", "harbor.ui.board.reputation"};
    private static final int[] ACCENT = {HarborLayout.GREEN, YELLOW, LILAC, CYAN, RED, TEAL};
    private static final String[] ICON = {"📈", "💰", "⭐", "🔷", "🏰", "⚑"};
    private static final int[] MEDAL = {0xFFF2D060, 0xFFC8D8DC, 0xFFC77E1F};   // or / argent / bronze
    private static final String[] RANK = {"①", "②", "③"};

    // ── tokens de rendu (charte Harbor métal, cf. MachineSkin/VoteScreen) ──
    private static final int TXT = MachineSkin.CREAM;
    private static final int TXT3 = MachineSkin.CREAM_FAINT;
    /** hauteur d'une ligne de classement (pas vertical = ROW_H). */
    private static final int ROW = HarborLayout.ROW_H - 2;

    private LeaderboardsDataPayload data;
    private long openedAt;
    private boolean captured;

    // ── texte préparé (zéro allocation par frame) ──────────────────────────
    /** tooltips de la carte progression (une liste de lignes par rang, null si sans détail). */
    private final List<List<Text>> tips = new ArrayList<>(3);
    private Text pinText;                 // « Toi : #12 · 1 340 pts » (ou pas classé)
    private List<Text> pinTip;            // décomposition de MON score (survol du pin)
    private int pinW;
    private Text emptyText;
    /** cache de layout : textes clippés par carte (invalidé si payload/largeur change). */
    private Text[][] rowName, rowValue;
    private Text[] boardTitle;
    private LeaderboardsDataPayload layoutData;
    private int layoutW = -1;
    /** tooltip à dessiner ce frame (posé pendant les cartes, dessiné en DERNIER). */
    private List<Text> hoverTip;

    public LeaderboardsScreen(LeaderboardsDataPayload data) {
        super(Text.translatable("harbor.ui.board.title"));
        this.data = data;
    }

    public void update(LeaderboardsDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    // ── préparation du texte (au changement de payload ou de largeur) ──────
    private void prepare(int colW) {
        layoutData = data;
        layoutW = colW;
        emptyText = t(tr("harbor.ui.board.empty"));

        int boards = Math.min(TITLE_KEY.length, data.boards().size());
        boardTitle = new Text[boards];
        rowName = new Text[boards][];
        rowValue = new Text[boards][];
        for (int b = 0; b < boards; b++) {
            String icon = b < ICON.length ? ICON[b] + " " : "";
            boardTitle[b] = t(clip("§l" + icon + tr(TITLE_KEY[b]), colW - 24));
            var rows = data.boards().get(b).rows();
            int n = Math.min(rows.size(), 3);
            rowName[b] = new Text[n];
            rowValue[b] = new Text[n];
            for (int i = 0; i < n; i++) {
                var row = rows.get(i);
                Text val = t(row.value());
                int vw = textRenderer.getWidth(val);
                String rk = i < RANK.length ? RANK[i] : "•";
                rowValue[b][i] = val;
                rowName[b][i] = t(rk + " " + clip(row.name(), colW - 34 - vw - HarborLayout.GAP));
            }
        }

        // tooltips progression : « §lPseudo » + une ligne par source (« · »).
        tips.clear();
        if (boards > 0) {
            var rows = data.boards().get(0).rows();
            for (int i = 0; i < rows.size() && i < 3; i++)
                tips.add(tipOf(rows.get(i).name(), rows.get(i).detail()));
        }

        // pin « TOI » : rang complet même hors du top affiché.
        pinText = data.myRank() > 0
                ? bold(t(tr("harbor.ui.board.you", data.myRank(), data.myValue())))
                : t(tr("harbor.ui.board.you.none"));
        pinW = textRenderer.getWidth(pinText);
        pinTip = data.myRank() > 0 ? tipOf(tr("harbor.ui.board.you.tip"), data.myDetail()) : null;
    }

    /** liste de lignes de tooltip : titre bold + décomposition, null si vide. */
    private List<Text> tipOf(String head, String detail) {
        if (detail == null || detail.isEmpty()) return null;
        List<Text> out = new ArrayList<>();
        out.add(t("§l" + head));
        for (String part : detail.split(" · ")) out.add(t(part));
        return out;
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        // le cadre descend du demi-débord réservé au mot-symbole (cf. VoteScreen)
        int over = MachineSkin.wordOverhang(W);
        int x = px();
        int y = Math.max(over + 2, py() + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.board.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // grille 3 colonnes × 2 lignes (6 tableaux, progression en premier)
        int gut = HarborLayout.GAP, cols = 3, rows = 2;
        int gridY = HarborLayout.contentY(bodyY);
        int gridBottom = y + H - 14;
        int colW = HarborLayout.colW(contentW, gut, cols);
        int cardH = (gridBottom - gridY - gut * (rows - 1)) / rows;

        if (layoutData != data || layoutW != colW) prepare(colW);
        hoverTip = null;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.board.headline"), contentW - 120, CREAM);

        // « TOI » épinglé en tête d'écran : mon rang de progression, toujours
        // visible même hors du top 3 (la carte n'a pas la place d'une 4ᵉ ligne).
        int pinX = x + pad + contentW - pinW, pinY = HarborLayout.titleY(bodyY);
        ctx.drawText(textRenderer, pinText, pinX, pinY,
                data.myRank() > 0 ? HarborLayout.GREEN : TXT3, false);
        if (pinTip != null && mouseX >= pinX - 2 && mouseX < x + pad + contentW + 2
                && mouseY >= pinY - 2 && mouseY < pinY + HarborLayout.TEXT_H + 2)
            hoverTip = pinTip;

        int boards = rowName.length;
        for (int b = 0; b < boards; b++) {
            int cxi = b % cols, cyi = b / cols;
            int cx = HarborLayout.colX(x + pad, contentW, gut, cols, cxi);
            int cy = gridY + cyi * (cardH + gut);
            renderBoard(ctx, cx, cy, colW, cardH, b, mouseX, mouseY);
        }
        super.render(ctx, mouseX, mouseY, delta);
        // tooltip en TOUT dernier : jamais entrelacé avec les passes des cartes.
        if (hoverTip != null) ctx.drawTooltip(textRenderer, hoverTip, mouseX, mouseY);
        // mot-symbole HARBOR : EN DERNIER (règle projet)
        MachineSkin.wordmark(ctx, x, y, W);
    }

    private void renderBoard(DrawContext ctx, int x, int y, int w, int h, int idx,
                             int mouseX, int mouseY) {
        int accent = ACCENT[idx];
        HarborShaders.shadow(ctx, x + 1, y + 3, w - 2, h - 2, 9, 6f, 0x3317242A);
        // carte NON cliquable : pas d'état de survol (ne pas suggérer une action)
        HarborLayout.rowBg(ctx, x, y, w, h, false, false);
        HarborShaders.rrect(ctx, x + 7, y + 7, 3, 12, 1.5f, accent);
        // titre du tableau + séparateur (en-tête de section, cf. HarborMachineScreen)
        ctx.drawText(textRenderer, boardTitle[idx], x + 16, y + 8, accent, false);
        HarborShaders.rrect(ctx, x + 8, y + 21, w - 16, 1, 0.5f, (accent & 0xFFFFFF) | 0x40000000);

        int n = rowName[idx].length;
        int ry = y + 26;
        if (n == 0) {
            HarborLayout.left(ctx, textRenderer, emptyText, x + 16, ry, ROW, TXT3);
            return;
        }
        boolean progress = idx == 0;
        for (int i = 0; i < n; i++) {
            int m = i < MEDAL.length ? MEDAL[i] : HarborLayout.SUBTLE;
            boolean me = progress && data.myRank() == i + 1;      // ma ligne, surlignée
            HarborLayout.rowBg(ctx, x + 6, ry, w - 12, ROW, me, false);
            // pseudo tronqué juste avant la colonne de score
            HarborLayout.left(ctx, textRenderer, rowName[idx][i], x + 12, ry, ROW, TXT);
            // score en COLONNE DROITE nette
            HarborLayout.right(ctx, textRenderer, rowValue[idx][i], x + w - 12, ry, ROW, m);
            // progression : décomposition du score au survol de la ligne
            if (progress && i < tips.size() && tips.get(i) != null
                    && mouseX >= x + 6 && mouseX < x + w - 6 && mouseY >= ry && mouseY < ry + ROW)
                hoverTip = tips.get(i);
            ry += HarborLayout.ROW_H;
        }
    }

    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
