package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Achievements;
import gg.echelon.harbor.network.AchievementsDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * SUCCÈS — DA MÉTAL commune aux écrans de bloc ({@link MachineSkin}), cadre
 * générique (aucun asset dédié « succès » dans la direction) : colonne de
 * gauche = les 8 branches (icône, nom, fraction), colonne de droite = la
 * liste défilante des succès de la branche sélectionnée, chaque carte
 * affichant nom / description / récompense, verrouillée (grisée, ton métal)
 * ou débloquée (timbrée verte).
 */
public class AchievementScreen extends Screen {

    private static final int BASE_W = 680, BASE_H = 420;

    private static final int LOCKED_STAMP = MachineSkin.WELL;   // carte non débloquée
    private static final int DONE_STAMP = 0xFF1E5C3E;           // carte débloquée (vert timbré)
    private static final int TEXT_DIM = MachineSkin.CREAM_DIM;
    private static final int TEXT_FAINT = MachineSkin.CREAM_FAINT;

    private long bits0, bits1;
    private int branch = 0;
    private long openedAt;
    private boolean captured;
    private float scroll, scrollTarget;
    private int contentH, viewH, viewX, viewY, viewW;
    private final List<int[]> sidebarZones = new ArrayList<>();   // x0,y0,x1,y1,branch
    private TextFieldWidget searchField;

    public AchievementScreen(AchievementsDataPayload data) {
        super(Text.translatable("harbor.ui.achievements.title"));
        this.bits0 = data.bits0();
        this.bits1 = data.bits1();
    }

    public void update(AchievementsDataPayload data) {
        this.bits0 = data.bits0();
        this.bits1 = data.bits1();
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        int x = px(), y = py();
        int rx = x + HarborLayout.PAD + 150 + HarborLayout.GAP + 6;
        int rw = x + winW() - HarborLayout.PAD - rx;
        int fy = HarborLayout.titleY(HarborUi.bodyY(y)) + 1;
        // largeur réservée : la pastille de progression (haut-droite) prend ~100 px
        searchField = new TextFieldWidget(textRenderer, rx, fy, Math.max(60, rw - 104), 14, Text.literal(""));
        searchField.setPlaceholder(Text.translatable("harbor.ui.achievements.search")
                .setStyle(FONT.withColor(0x99A6BD)));
        searchField.setDrawsBackground(false);
        searchField.setMaxLength(32);
        searchField.setEditableColor(0xF2E9DA);
        addDrawableChild(searchField);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render()
    }

    private boolean done(int idx) {
        return idx < 64 ? (bits0 & (1L << idx)) != 0 : (bits1 & (1L << (idx - 64))) != 0;
    }

    private int totalInBranch(int b) {
        int n = 0;
        for (Achievements.Ach a : Achievements.ACH) if (a.branch() == b) n++;
        return n;
    }

    private int doneCountInBranch(int b) {
        int n = 0;
        for (int i = 0; i < Achievements.ACH.length; i++)
            if (Achievements.ACH[i].branch() == b && done(i)) n++;
        return n;
    }

    private int totalDone() {
        return Long.bitCount(bits0) + Long.bitCount(bits1);
    }

    private int winW() { return Math.min(BASE_W, width - 20); }
    private int winH() { return Math.min(BASE_H, height - 20); }
    private int px() { return width / 2 - winW() / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
    private int py() {
        int over = MachineSkin.wordOverhang(winW());
        return Math.max(over + 2, height / 2 - winH() / 2 + over / 2);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int W = winW(), H = winH();
        int x = px(), y = py() + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.achievements.title")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        String prog = "🏆 " + totalDone() + " / " + Achievements.TOTAL;
        HarborLayout.badge(ctx, textRenderer, prog, x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 17, HarborLayout.GOLD);

        // ── barre de recherche : filtre toutes branches confondues ──
        String query = searchField.getText().trim().toLowerCase(java.util.Locale.ROOT);
        HarborShaders.rrect(ctx, searchField.getX() - 20, searchField.getY() - 2,
                searchField.getWidth() + 24, 18, 5, 0x33000000);
        HarborShaders.embossInset(ctx, searchField.getX() - 20, searchField.getY() - 2,
                searchField.getWidth() + 24, 18, 5);
        HarborLayout.label(ctx, textRenderer, t("🔎"), searchField.getX() - 20, searchField.getY() - 2, 18, 18,
                query.isEmpty() ? TEXT_FAINT : HarborLayout.GREEN);

        int top = HarborLayout.contentY(bodyY) - 12;

        // ── colonne gauche : les 8 branches (masquée pendant une recherche active) ──
        int lx = x + HarborLayout.PAD, lw = 150;
        sidebarZones.clear();
        if (query.isEmpty()) {
            int rowH = 34, ry = top;
            for (int b = 0; b < Achievements.BRANCH_COUNT; b++) {
                boolean sel = b == branch;
                boolean hov = HarborLayout.hit(mouseX, mouseY, lx, ry, lw, rowH - 4);
                HarborLayout.rowBg(ctx, lx, ry, lw, rowH - 4, sel, hov && !sel);
                HarborShaders.rrect(ctx, lx + 5, ry + 5, 20, 20, 6, 0x2EFFFFFF);
                HarborLayout.label(ctx, textRenderer, t(Achievements.BRANCH_ICONS[b]), lx + 5, ry + 5, 20, 20,
                        sel ? HarborLayout.GREEN : TEXT_DIM);
                ctx.drawText(textRenderer, t(Achievements.BRANCH_NAMES[b]), lx + 32, ry + 6,
                        sel ? CREAM : TEXT_DIM, false);
                int have = doneCountInBranch(b), haveTotal = totalInBranch(b);
                ctx.drawText(textRenderer, t(have + " / " + haveTotal), lx + 32, ry + 18,
                        have >= haveTotal ? HarborLayout.GOLD : TEXT_FAINT, false);
                // jauge de progression de la branche (détail supplémentaire :
                // même donnée que le texte have/haveTotal, juste visualisée)
                int gw = lw - 37, gy2 = ry + 28;
                HarborShaders.rrect(ctx, lx + 32, gy2, gw, 3, 1.5f, MachineSkin.WELL);
                float bf = haveTotal <= 0 ? 0f : have / (float) haveTotal;
                if (bf > 0) HarborShaders.rrect(ctx, lx + 32, gy2, gw * bf, 3, 1.5f,
                        have >= haveTotal ? HarborLayout.GOLD : HarborLayout.GREEN);
                sidebarZones.add(new int[]{lx, ry, lx + lw, ry + rowH - 4, b});
                ry += rowH;
            }
        } else {
            // pendant la recherche : la colonne gauche affiche juste le compte de résultats
            int n = 0;
            for (Achievements.Ach a : Achievements.ACH)
                if (matches(a, query)) n++;
            ctx.drawText(textRenderer, t(tr("harbor.ui.achievements.results", n)), lx, top, TEXT_DIM, false);
        }

        // ── colonne droite : la liste défilante des succès de la branche ──
        int rx = lx + lw + HarborLayout.GAP + 6;
        int rw = x + W - HarborLayout.PAD - rx;
        int rTop = top, rBottom = y + H - 16;
        viewX = rx; viewY = rTop; viewW = rw; viewH = rBottom - rTop;

        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < Achievements.ACH.length; i++) {
            Achievements.Ach a = Achievements.ACH[i];
            if (query.isEmpty() ? a.branch() == branch : matches(a, query)) ids.add(i);
        }

        int cardH = 40, cardGap = 6;
        contentH = ids.size() * (cardH + cardGap);
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;

        ctx.enableScissor(viewX, viewY, viewX + viewW, viewY + viewH);
        int cy = rTop - (int) scroll;
        for (int idx : ids) {
            if (cy + cardH >= rTop - 4 && cy <= rBottom + 4) {
                Achievements.Ach a = Achievements.ACH[idx];
                boolean ok = done(idx);
                HarborShaders.stampPlain(ctx, rx, cy, rw, cardH, ok ? DONE_STAMP : LOCKED_STAMP);

                int isz = 24;
                HarborShaders.rrect(ctx, rx + 6, cy + (cardH - isz) / 2f, isz, isz, 6,
                        ok ? 0x335AE68C : 0x22FFFFFF);
                HarborLayout.label(ctx, textRenderer, t(ok ? "✔" : a.icon()), rx + 6, cy + (cardH - isz) / 2, isz, isz,
                        ok ? HarborLayout.GREEN : TEXT_FAINT);

                String rwd = reward(a);
                int rwdW = rwd.isEmpty() ? 0 : textRenderer.getWidth(t(rwd)) + 10;
                int textX = rx + 6 + isz + 10, textW = rw - (isz + 16) - rwdW - HarborLayout.GAP;
                ctx.drawText(textRenderer, t(clip(a.name(), textW)), textX, cy + 6,
                        ok ? HarborLayout.GOLD : CREAM, false);
                String descLine = query.isEmpty() ? a.desc()
                        : Achievements.BRANCH_ICONS[a.branch()] + " " + Achievements.BRANCH_NAMES[a.branch()] + " — " + a.desc();
                ctx.drawText(textRenderer, t(clip(descLine, textW)), textX, cy + 19,
                        ok ? TEXT_DIM : TEXT_FAINT, false);
                if (!rwd.isEmpty())
                    HarborLayout.right(ctx, textRenderer, rwd, rx + rw - 8, cy, cardH,
                            ok ? TEXT_FAINT : HarborLayout.GOLD);
            }
            cy += cardH + cardGap;
        }
        ctx.disableScissor();
        HarborLayout.scrollbar(ctx, rx + rw - 3, rTop, viewH, contentH, viewH, (int) scroll);

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    private static String reward(Achievements.Ach a) {
        StringBuilder sb = new StringBuilder();
        if (a.keys() > 0) sb.append("🗝").append(a.keys()).append(' ');
        if (a.emeralds() > 0) sb.append("◆").append(a.emeralds()).append(' ');
        if (a.coinz() > 0) sb.append("❖").append(a.coinz());
        return sb.toString().trim();
    }

    /** vrai si le nom OU la description contient {@code query} (déjà en minuscules). */
    private static boolean matches(Achievements.Ach a, String query) {
        return a.name().toLowerCase(java.util.Locale.ROOT).contains(query)
                || a.desc().toLowerCase(java.util.Locale.ROOT).contains(query);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : sidebarZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (branch != z[4]) {
                    branch = z[4];
                    scroll = scrollTarget = 0;
                    sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
                }
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (HarborLayout.hit(mx, my, viewX, viewY, viewW, viewH)) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) vAmount * 26f, 0,
                    Math.max(0, contentH - viewH));
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
