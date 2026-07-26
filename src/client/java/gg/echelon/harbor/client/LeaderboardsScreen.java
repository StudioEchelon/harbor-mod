package gg.echelon.harbor.client;

import gg.echelon.harbor.network.LeaderboardsDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * CLASSEMENTS (Phase 5) — dossier bleu royal plein écran (DA Harbor, patron
 * {@link VoyagesScreen}), en LECTURE SEULE. Les 5 tableaux (richesse, prestige,
 * echelonium, donjons, réputation) en grille de cartes, top 3 par carte avec
 * médailles or/argent/bronze. Aucune action : agrégateur d'affichage.
 */
public class LeaderboardsScreen extends Screen {

    private static final int W = 560, H = 316;

    /** titres (ordre fixe = ordre serveur) + accent DA par tableau. */
    private static final String[] TITLE_KEY = {
            "harbor.ui.board.coinz", "harbor.ui.board.prestige", "harbor.ui.board.echelonium",
            "harbor.ui.board.dungeons", "harbor.ui.board.reputation"};
    private static final int[] ACCENT = {YELLOW, LILAC, CYAN, RED, TEAL};
    private static final int[] MEDAL = {0xFFF2D060, 0xFFC8D8DC, 0xFFC77E1F};   // or / argent / bronze
    private static final String[] RANK = {"①", "②", "③"};

    // ── tokens de rendu (charte Harbor) ────────────────────────────────────
    private static final int TXT = HarborLayout.CREAM;
    private static final int TXT3 = HarborLayout.SUBTLE;
    /** hauteur d'une ligne de classement (pas vertical = ROW_H). */
    private static final int ROW = HarborLayout.ROW_H - 2;

    private LeaderboardsDataPayload data;
    private long openedAt;
    private boolean captured;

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

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.board.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.board.headline"), contentW - 120, CREAM);

        // grille 3 colonnes × 2 lignes (5 tableaux, dernière case vide)
        int gut = HarborLayout.GAP, cols = 3, rows = 2;
        int gridY = HarborLayout.contentY(bodyY);
        int gridBottom = y + H - 14;
        int colW = HarborLayout.colW(contentW, gut, cols);
        int cardH = (gridBottom - gridY - gut * (rows - 1)) / rows;

        int boards = Math.min(TITLE_KEY.length, data.boards().size());
        for (int b = 0; b < boards; b++) {
            int cxi = b % cols, cyi = b / cols;
            int cx = HarborLayout.colX(x + pad, contentW, gut, cols, cxi);
            int cy = gridY + cyi * (cardH + gut);
            renderBoard(ctx, cx, cy, colW, cardH, b, mouseX, mouseY);
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    private void renderBoard(DrawContext ctx, int x, int y, int w, int h, int idx,
                             int mouseX, int mouseY) {
        int accent = ACCENT[idx];
        HarborShaders.shadow(ctx, x + 1, y + 3, w - 2, h - 2, 9, 6f, 0x3317242A);
        // carte NON cliquable : pas d'état de survol (ne pas suggérer une action)
        HarborLayout.rowBg(ctx, x, y, w, h, false, false);
        HarborShaders.rrect(ctx, x + 7, y + 7, 3, 12, 1.5f, accent);
        // titre du tableau
        ctx.drawText(textRenderer, t(clip("§l" + tr(TITLE_KEY[idx]), w - 24)),
                x + 16, y + 8, accent, false);

        var rows = data.boards().get(idx).rows();
        int ry = y + 26;
        if (rows.isEmpty()) {
            HarborLayout.left(ctx, textRenderer, t(tr("harbor.ui.board.empty")),
                    x + 16, ry, ROW, TXT3);
            return;
        }
        for (int i = 0; i < rows.size() && i < 3; i++) {
            var row = rows.get(i);
            int m = i < MEDAL.length ? MEDAL[i] : HarborLayout.SUBTLE;
            String rk = i < RANK.length ? RANK[i] : "•";
            String val = row.value();
            int vw = textRenderer.getWidth(t(val));

            HarborLayout.rowBg(ctx, x + 6, ry, w - 12, ROW, false, false);
            // pseudo tronqué juste avant la colonne de score
            HarborLayout.left(ctx, textRenderer,
                    t(rk + " " + clip(row.name(), w - 34 - vw - HarborLayout.GAP)),
                    x + 12, ry, ROW, TXT);
            // score en COLONNE DROITE nette
            HarborLayout.right(ctx, textRenderer, val, x + w - 12, ry, ROW, m);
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
