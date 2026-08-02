package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Ranks;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /rang v2 — onglet MON RANG (médaillon, progression épique, avantages
 * cumulés) et onglet L'ÉCHELLE (les 8 rangs, médaillons colorés, barre vivante).
 *
 * <p>Cadre métal {@link MachineSkin} (aucun asset {@code HarborAsset} dédié
 * aux rangs).</p>
 */
public class RanksScreen extends Screen {

    private static final int W = 540, H = 340;

    // ── couleurs PROPRES à cet écran (tout le reste vient des tokens du kit) ──
    /** disque de médaillon verrouillé + son glyphe cadenas. */
    private static final int MEDAL_LOCKED = 0xFF2A3A46, MEDAL_LOCK_ICON = 0x66FFFFFF;
    /** ombre portée sous un médaillon + encre du glyphe déverrouillé. */
    private static final int MEDAL_SHADOW = 0x9A060B0F, MEDAL_ICON = 0xFF10181E;
    /** bleu ciel opaque des intitulés de section de la fiche. */
    private static final int SKY = 0xFFA8D4EE;
    /** fond creux d'une jauge (grande fiche / mini-barre de ligne). */
    private static final int TRACK = 0x8010181E, TRACK_THIN = 0x3010181E;
    /** libellé « rang maximal atteint ». */
    private static final int MAXED = 0xFF7CFFE8;
    /** teintes de ligne d'échelle : rang verrouillé, heures, bonus. */
    private static final int ROW_LOCKED = 0x6AAFC4D6, ROW_HOURS = 0x88A8C4D6;
    private static final int ROW_HOURS_CUR = 0xFF6A5A32;
    private static final int BONUS_ON = 0xFF9BE8A7, BONUS_OFF = 0x5AAFC4D6;

    private final long ticks;
    private int tab = 0;
    private long openedAt;
    private boolean captured;

    public RanksScreen(long ticks) {
        super(Text.translatable("harbor.ui.ranks.title"));
        this.ticks = ticks;
    }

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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    private int idx() {
        double hours = ticks / 72000.0;
        int idx = 0;
        for (int i = 0; i < Ranks.RANKS.length; i++) if (hours >= Ranks.RANKS[i].hours()) idx = i;
        return idx;
    }

    /** médaillon de rang : disque SDF coloré + anneau + icône. */
    private void medallion(DrawContext ctx, float cx, float cy, float r, Ranks.Rank rank,
                           boolean unlocked, float pulse) {
        int col = unlocked ? 0xFF000000 | rank.color() : MEDAL_LOCKED;
        HarborShaders.rrect(ctx, cx - r, cy - r + 2, r * 2, r * 2, r, MEDAL_SHADOW);     // ombre
        HarborShaders.rrect(ctx, cx - r, cy - r, r * 2, r * 2, r, col, 0, 0, 0.08f);     // disque
        if (unlocked && pulse > 0) {
            HarborShaders.outline(ctx, cx - r - 3, cy - r - 3, r * 2 + 6, r * 2 + 6,
                    r + 3, 1.4f, ((int) (0x90 * pulse) << 24) | (rank.color() & 0xFFFFFF));
        }
        var icon = t(unlocked ? rank.icon() : "🔒");
        ctx.drawText(textRenderer, icon, (int) (cx - textRenderer.getWidth(icon) / 2f),
                (int) (cy - 4), unlocked ? MEDAL_ICON : MEDAL_LOCK_ICON, false);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        this._hoverTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.ranks.tab.mine"), tr("harbor.ui.ranks.tab.ladder")}, tab, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        double hours = ticks / 72000.0;
        String hTxt = tr("harbor.ui.ranks.hours_at_sea", String.format("%.1f", hours));
        int badgeW = HarborLayout.badge(ctx, textRenderer, hTxt, x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        // largeur restante pour les titres display des deux onglets
        int titleW = W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP;

        if (tab == 0) renderMine(ctx, x, bodyY, titleW, now, hours);
        else renderLadder(ctx, x, bodyY, titleW, now, hours, mouseX, mouseY);
        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    // ── MON RANG : médaillon géant + progression + avantages ─────────────
    private void renderMine(DrawContext ctx, int x, int bodyY, int titleW, long now, double hours) {
        int i = idx();
        var r = Ranks.RANKS[i];
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.ranks.mine_headline"), titleW, MachineSkin.CREAM);

        // médaillon géant qui respire
        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.003);
        medallion(ctx, x + 88, bodyY + 118, 42, r, true, pulse);
        var name = big(r.name());
        ctx.drawText(textRenderer, name, x + 88 - textRenderer.getWidth(name) / 2, bodyY + 176,
                0xFF000000 | r.color(), false);

        // fiche droite : progression + avantages (conteneur CREUX → embossInset)
        int dx = x + 200, dw = W - 200 - HarborLayout.PAD + 2;
        int cardY = HarborLayout.contentY(bodyY);
        // séparateur métal entre le médaillon et la fiche
        HarborShaders.rrect(ctx, dx - 20, cardY, 1, H - 118, 0.5f, 0x332C221A);
        HarborShaders.rrect(ctx, dx - 8, cardY, dw + 16, H - 118, HarborLayout.RADIUS,
                HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, dx - 8, cardY, dw + 16, H - 118, HarborLayout.RADIUS);

        if (i < Ranks.RANKS.length - 1) {
            var next = Ranks.RANKS[i + 1];
            float p = MathHelper.clamp((float) ((hours - r.hours()) / (double) (next.hours() - r.hours())), 0f, 1f);
            ctx.drawText(textRenderer, t(tr("harbor.ui.ranks.next")), dx + 6, bodyY + 52, SKY, false);
            ctx.drawText(textRenderer, t(clip(next.icon() + " " + next.name(), dw - 12)), dx + 6, bodyY + 66,
                    0xFF000000 | next.color(), false);
            // grande barre SDF avec tête lumineuse
            float bw = dw - 12, bh = 10;
            HarborShaders.rrect(ctx, dx + 6, bodyY + 84, bw, bh, bh / 2f, TRACK);
            float fill = Math.max(bh, bw * p);
            HarborShaders.rrect(ctx, dx + 6, bodyY + 84, fill, bh, bh / 2f,
                    0xFF000000 | next.color(), 0, 0, 0.06f);
            HarborShaders.embossInset(ctx, dx + 6, bodyY + 84, bw, bh, bh / 2f); // barre creusée
            float gl = 0.5f + 0.5f * (float) Math.sin(now * 0.006);
            HarborShaders.rrect(ctx, dx + 6 + fill - 7, bodyY + 85.5f, 7, bh - 3, (bh - 3) / 2f,
                    ((int) (0xFF * gl) << 24) | 0xFFFFFF);
            String left = tr("harbor.ui.ranks.hours_left", String.format("%.1f", Math.max(0, next.hours() - hours)));
            ctx.drawText(textRenderer, t(left), dx + 6, bodyY + 100, HarborLayout.PALE, false);
        } else {
            ctx.drawText(textRenderer, t(tr("harbor.ui.ranks.max")), dx + 6, bodyY + 60, MAXED, false);
        }

        ctx.drawText(textRenderer, t(tr("harbor.ui.ranks.perks")), dx + 6, bodyY + 124, SKY, false);
        String[] perks = {
                tr("harbor.ui.ranks.perk.hearts", i / 2),
                tr("harbor.ui.ranks.perk.sales", i * 5),
                tr("harbor.ui.ranks.perk.badge", r.icon(), r.name()),
        };
        for (int k = 0; k < perks.length; k++) {
            ctx.drawText(textRenderer, t(clip(perks[k], dw - 12)), dx + 6,
                    bodyY + 140 + k * 15, MachineSkin.CREAM, false);
        }
        ctx.drawText(textRenderer, t(tr("harbor.ui.ranks.footer")),
                x + HarborLayout.PAD, bodyY + H - 52, HarborLayout.PALE, false);
    }

    // ── L'ÉCHELLE : les 8 rangs, médaillons + barre vivante ───────────────
    private void renderLadder(DrawContext ctx, int x, int bodyY, int titleW, long now, double hours,
                              int mouseX, int mouseY) {
        int cur = idx();
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.ranks.ladder_headline"), titleW, MachineSkin.CREAM);

        // liste à hauteur de ligne UNIQUE (ROW_H) dans un conteneur creux
        final int pitch = HarborLayout.ROW_H;
        final int rowH = pitch - 4;
        final int rw = W - HarborLayout.PAD * 2;
        int listY = HarborLayout.contentY(bodyY) + HarborLayout.GAP;
        int boxH = Ranks.RANKS.length * pitch + 10;
        HarborShaders.rrect(ctx, x + 14, listY - 6, W - 28, boxH, HarborLayout.RADIUS,
                HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, x + 14, listY - 6, W - 28, boxH, HarborLayout.RADIUS);

        for (int i = 0; i < Ranks.RANKS.length; i++) {
            var r = Ranks.RANKS[i];
            boolean unlocked = i <= cur, current = i == cur;
            float rowEase = MathHelper.clamp((now - openedAt - 35L * i) / 220f, 0f, 1f);
            rowEase = 1 - (1 - rowEase) * (1 - rowEase);
            int rx = x + HarborLayout.PAD - (int) ((1 - rowEase) * 30);
            int ry = listY + i * pitch;
            boolean hover = HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rowH);
            if (current) {
                // le rang courant garde le fond « papier crème » signature de l'écran
                HarborShaders.rrect(ctx, rx, ry, rw, rowH, 9, MachineSkin.CREAM);
                HarborShaders.embossTop(ctx, rx, ry, rw, rowH, 9);
            } else {
                HarborLayout.rowBg(ctx, rx, ry, rw, rowH, false, hover);
            }
            medallion(ctx, rx + 16, ry + rowH / 2f, 10, r, unlocked,
                    current ? 0.5f + 0.5f * (float) Math.sin(now * 0.004) : 0f);

            // bonus (colonne de chiffres) : bord droit commun, aligné à droite
            String bonus = (i / 2 > 0 ? "+" + (i / 2) + "❤  " : "") + "+" + (i * 5) + "%◆";
            int bonusRight = rx + rw - HarborLayout.GAP;
            HarborLayout.right(ctx, textRenderer, bonus, bonusRight, ry + 4, HarborLayout.TEXT_H,
                    current ? GREEN : unlocked ? BONUS_ON : BONUS_OFF);

            int nameW = bonusRight - textRenderer.getWidth(t(bonus)) - HarborLayout.GAP - (rx + 34);
            ctx.drawText(textRenderer, t(clip(r.name(), nameW)), rx + 34, ry + 4,
                    current ? INK : unlocked ? 0xFF000000 | r.color() : ROW_LOCKED, false);
            ctx.drawText(textRenderer, t(r.hours() + " h"), rx + 34, ry + 16,
                    current ? ROW_HOURS_CUR : ROW_HOURS, false);
            if (current && i < Ranks.RANKS.length - 1) {
                var next = Ranks.RANKS[i + 1];
                float p = MathHelper.clamp((float) ((hours - r.hours()) / (double) (next.hours() - r.hours())), 0f, 1f);
                float bw = 96, bh = 5;
                float gx = bonusRight - bw;
                HarborShaders.rrect(ctx, gx, ry + 17, bw, bh, bh / 2f, TRACK_THIN);
                HarborShaders.rrect(ctx, gx, ry + 17, Math.max(bh, bw * p), bh, bh / 2f, GOLD);
            }
        }
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private int _hoverTab = -1;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (_hoverTab >= 0) {
            tab = _hoverTab;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
