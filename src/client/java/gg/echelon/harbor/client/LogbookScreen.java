package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Logbook;
import gg.echelon.harbor.network.LogbookActionPayload;
import gg.echelon.harbor.network.LogbookDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * JOURNAL DE BORD — dossier plein écran DA Harbor.
 * Onglet OBJECTIFS : les 10 quêtes de découverte, cochées, avec récompenses
 * et barre d'avancement globale. Onglet LIVRE DE MER : statistiques du joueur
 * (distance, profondeur, chasse, pêche, temps en mer) + récompense du jour.
 */
public class LogbookScreen extends Screen {

    private static final int W = 540, H = 340;

    // ── couleurs PROPRES à cet écran ────────────────────────────────────────
    private static final int TRACK = 0x8010181E;      // piste des jauges
    private static final int OFF_BOX = 0x552A3A46;    // case/pilule inactive
    private static final int ICE = 0xAADCE6FF;        // texte secondaire
    private static final int ICE_DIM = 0x88DCE6FF;    // texte tertiaire / inactif
    private static final int DONE = 0xFF9BE8A7;       // quête accomplie
    private static final int DONE_DIM = 0x669BE8A7;   // description d'une quête accomplie
    private static final int REWARD = 0xFFFFD060;     // récompense à prendre
    private static final int REWARD_DIM = 0x66FFD060; // récompense déjà prise
    private static final int STAT_ICON = 0xFF8FD8FF;  // pictogramme de statistique

    private LogbookDataPayload data;
    private int tab = 0;
    private long openedAt;
    private boolean captured;
    private int hoverTab = -1;
    private boolean hoverClaim;

    public LogbookScreen(LogbookDataPayload data) {
        super(Text.translatable("harbor.ui.logbook.title"));
        this.data = data;
    }

    /** rafraîchit l'écran déjà ouvert (après avoir réclamé la récompense). */
    public void update(LogbookDataPayload d) { this.data = d; }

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
        // NO-OP : fond peint en tête de render()
    }

    private int doneCount() { return Long.bitCount(data.quests()); }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = height / 2 - H / 2 + (int) ((1 - open) * 26);

        hoverTab = HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.logbook.tab.quests"), tr("harbor.ui.logbook.tab.stats")}, tab, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        // pastille d'avancement en haut à droite (badge du kit → largeur mesurée)
        String prog = "📜 " + doneCount() + " / " + Logbook.QUESTS.length;
        int badgeW = HarborLayout.badge(ctx, textRenderer, prog, x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 17, HarborLayout.GOLD);
        int titleW = W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP;

        if (tab == 0) renderQuests(ctx, x, bodyY, titleW, now);
        else renderStats(ctx, x, bodyY, titleW, now, mouseX, mouseY);
        super.render(ctx, mouseX, mouseY, delta);
    }

    // ── OBJECTIFS ────────────────────────────────────────────────────────
    private void renderQuests(DrawContext ctx, int x, int bodyY, int titleW, long now) {
        int px0 = x + HarborLayout.PAD;
        HarborLayout.title(ctx, textRenderer, px0, HarborLayout.titleY(bodyY),
                tr("harbor.ui.logbook.quests_headline"), titleW, CREAM);

        // barre d'avancement globale — SOUS le bloc titre (plus de chevauchement)
        float p = doneCount() / (float) Logbook.QUESTS.length;
        float bw = W - HarborLayout.PAD * 2, bh = 8;
        int barY = HarborLayout.contentY(bodyY);
        HarborShaders.rrect(ctx, px0, barY, bw, bh, bh / 2f, TRACK);
        HarborShaders.rrect(ctx, px0, barY, Math.max(bh, bw * p), bh, bh / 2f, HarborLayout.GREEN);
        HarborShaders.embossInset(ctx, px0, barY, bw, bh, bh / 2f); // barre creusée

        // 10 quêtes : hauteur de ligne unique, contrainte par la hauteur du dossier
        final int rowH = 26;
        int listY = barY + (int) bh + 4;
        int boxH = Logbook.QUESTS.length * rowH + 8;
        HarborShaders.rrect(ctx, x + 14, listY - 6, W - 28, boxH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, x + 14, listY - 6, W - 28, boxH, HarborLayout.RADIUS); // liste creusée
        for (int i = 0; i < Logbook.QUESTS.length; i++) {
            var q = Logbook.QUESTS[i];
            boolean ok = (data.quests() & (1L << i)) != 0;
            float rowEase = MathHelper.clamp((now - openedAt - 28L * i) / 200f, 0f, 1f);
            rowEase = 1 - (1 - rowEase) * (1 - rowEase);
            int rx = px0 - 4 - (int) ((1 - rowEase) * 26);
            int ry = listY + i * rowH;
            int rw0 = W - 28 - (rx - (x + 14)) - 8;

            // ligne de liste du kit (accomplie = état « sélectionné »)
            HarborLayout.rowBg(ctx, rx, ry, rw0, rowH - 2, ok, false);

            // case à cocher
            HarborShaders.rrect(ctx, rx + 4, ry + 4, 14, 14, 5, ok ? HarborLayout.GREEN : OFF_BOX);
            HarborShaders.embossInset(ctx, rx + 4, ry + 4, 14, 14, 5); // case creusée
            HarborLayout.label(ctx, textRenderer, t(ok ? "✔" : q.icon()), rx + 4, ry + 4, 14, 14,
                    ok ? HarborLayout.NAVY : ICE_DIM);

            // récompense : colonne de chiffres alignée à DROITE
            String rwd = (q.keys() > 0 ? "🗝×" + q.keys() + "  " : "")
                    + (q.emeralds() > 0 ? "◆" + q.emeralds() : "");
            int rightX = rx + rw0 - HarborLayout.GAP;
            if (!rwd.isEmpty()) {
                HarborLayout.right(ctx, textRenderer, rwd, rightX, ry, rowH - 2,
                        ok ? REWARD_DIM : REWARD);
            }

            int textX = rx + 26;
            int textW = rightX - textRenderer.getWidth(t(rwd)) - HarborLayout.GAP - textX;
            ctx.drawText(textRenderer, t(clip(q.name(), textW)), textX, ry + 3,
                    ok ? DONE : CREAM, false);
            ctx.drawText(textRenderer, t(clip(q.desc(), textW)), textX, ry + 13,
                    ok ? DONE_DIM : ICE, false);
        }
    }

    // ── LIVRE DE MER : statistiques + récompense du jour ──────────────────
    private void renderStats(DrawContext ctx, int x, int bodyY, int titleW, long now, int mouseX, int mouseY) {
        int px0 = x + HarborLayout.PAD;
        HarborLayout.title(ctx, textRenderer, px0, HarborLayout.titleY(bodyY),
                tr("harbor.ui.logbook.stats_headline"), titleW, CREAM);
        int top = HarborLayout.contentY(bodyY);

        String[][] stats = {
                {"🧭", tr("harbor.ui.logbook.stat.distance"), fmtDist(data.distM())},
                {"🌑", tr("harbor.ui.logbook.stat.depth"), data.depthM() + " m"},
                {"🐙", tr("harbor.ui.logbook.stat.krakens"), String.valueOf(data.krakens())},
                {"🦈", tr("harbor.ui.logbook.stat.sharks"), String.valueOf(data.sharks())},
                {"🐟", tr("harbor.ui.logbook.stat.fish"), String.valueOf(data.fish())},
                {"⌛", tr("harbor.ui.logbook.stat.time"), String.format("%.1f h", data.playTicks() / 72000.0)},
                {"🗳", tr("harbor.ui.logbook.stat.votes"), String.valueOf(data.votes())},
        };
        final int gut = HarborLayout.GAP + 4;
        int gridW = W - HarborLayout.PAD * 2;
        int cardW = HarborLayout.colW(gridW, gut, 2), cardH = 34;
        for (int i = 0; i < stats.length; i++) {
            int cx = HarborLayout.colX(px0, gridW, gut, 2, i % 2);
            int cy = top + (i / 2) * (cardH + HarborLayout.GAP);
            float ease = MathHelper.clamp((now - openedAt - 30L * i) / 200f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int dy = (int) ((1 - ease) * 8);
            HarborShaders.rrect(ctx, cx, cy + dy, cardW, cardH, 9, HarborLayout.PANEL_BG);
            HarborShaders.embossTop(ctx, cx, cy + dy, cardW, cardH, 9); // carte bombée
            ctx.drawText(textRenderer, t(stats[i][0]), cx + 10, cy + 12, STAT_ICON, false);
            ctx.drawText(textRenderer, t(clip(stats[i][1], cardW - 38)), cx + 28, cy + 6, ICE, false);
            // valeur numérique : alignée à DROITE de la carte
            HarborLayout.right(ctx, textRenderer, stats[i][2], cx + cardW - 10, cy + 14,
                    HarborLayout.TEXT_H, HarborLayout.GOLD);
        }

        // récompense du jour (dernière ligne, pleine largeur)
        int ry = top + ((stats.length + 1) / 2) * (cardH + HarborLayout.GAP) + 4;
        HarborShaders.rrect(ctx, px0, ry, gridW, 40, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossTop(ctx, px0, ry, gridW, 40, HarborLayout.RADIUS); // carte bombée

        int bw2 = 110, bx = px0 + gridW - bw2 - HarborLayout.GAP, by = ry + 10;
        int dailyW = bx - HarborLayout.GAP - (px0 + 12);
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.logbook.daily", data.streak()), dailyW)),
                px0 + 12, ry + 8, CREAM, false);
        int day = Math.min(Math.max(data.streak(), 0) + (data.canClaim() ? 1 : 0), 7);
        ctx.drawText(textRenderer, t(clip(tr("harbor.ui.logbook.daily_reward",
                        Logbook.dailyKeys(day), Logbook.dailyEmeralds(day)), dailyW)),
                px0 + 12, ry + 22, REWARD, false);

        // un SEUL bouton du kit, état désactivé quand la prime est déjà prise
        hoverClaim = data.canClaim() && HarborLayout.hit(mouseX, mouseY, bx, by, bw2, 20);
        HarborLayout.button(ctx, textRenderer, bx, by, bw2, 20,
                data.canClaim() ? tr("harbor.ui.logbook.claim") : tr("harbor.ui.logbook.claimed"),
                hoverClaim, data.canClaim(), TEAL);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private static String fmtDist(int m) {
        return m >= 1000 ? String.format("%.1f km", m / 1000f) : m + " m";
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hoverTab >= 0) {
            tab = hoverTab;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        if (hoverClaim && data.canClaim()) {
            ClientPlayNetworking.send(new LogbookActionPayload(0));
            sfx(net.minecraft.sound.SoundEvents.ENTITY_PLAYER_LEVELUP, 1.2f);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
