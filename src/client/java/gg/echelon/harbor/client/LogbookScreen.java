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
 * JOURNAL DE BORD — cadre métal {@link MachineSkin} (pas d'asset dédié
 * « journal » dans {@code HarborAsset/} : cadre générique des machines/CoinZ,
 * plus le timbre — les cartes internes sont maintenant bombées, pas gravées).
 * Onglet OBJECTIFS : les 10 quêtes de découverte, cochées, avec récompenses
 * et barre d'avancement globale. Onglet LIVRE DE MER : statistiques du joueur
 * (distance, profondeur, chasse, pêche, temps en mer) + récompense du jour.
 */
public class LogbookScreen extends Screen {

    private static final int W = 540, H = 340;

    // ── couleurs PROPRES à cet écran ────────────────────────────────────────
    private static final int TRACK = 0x8010181E;      // piste des jauges
    private static final int ICE = 0xAADCE6FF;        // texte secondaire
    private static final int ICE_DIM = 0x88DCE6FF;    // texte tertiaire / inactif
    private static final int DONE = 0xFF9BE8A7;       // quête accomplie
    private static final int DONE_DIM = 0x669BE8A7;   // description d'une quête accomplie
    private static final int REWARD = 0xFFFFD060;     // récompense à prendre
    private static final int REWARD_DIM = 0x66FFD060; // récompense déjà prise
    private static final int STAT_ICON = 0xFF8FD8FF;  // pictogramme de statistique
    // cartes bombées (rrect + embossTop) — couleurs OPAQUES, plus de timbre
    private static final int HERO_STAMP = 0xFF123D30;   // carte « prochain cap » (jade profond)
    private static final int CARD_STAMP = 0xFF16262C;   // carte de quête à faire
    private static final int CARD_DONE = 0xFF16352A;    // carte de quête accomplie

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

    /** échelle d'affichage : le dossier 540×340 rétrécit dans les petites
     *  fenêtres au lieu d'être coupé par les bords. */
    private float uiScale() {
        return Math.min(1f, Math.min((height - 16) / (float) H, (width - 16) / (float) W));
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);

        // tout l'écran est dessiné dans un repère réduit centré ; la souris est
        // ramenée dans ce même repère pour que les zones de clic restent justes.
        float s = uiScale();
        int amx = (int) (width / 2f + (mouseX - width / 2f) / s);
        int amy = (int) (height / 2f + (mouseY - height / 2f) / s);
        ctx.getMatrices().push();
        ctx.getMatrices().translate(width / 2f, height / 2f, 0);
        ctx.getMatrices().scale(s, s, 1f);
        ctx.getMatrices().translate(-width / 2f, -height / 2f, 0);

        // le cadre descend du demi-débord réservé au mot-symbole (cf. VoteScreen)
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        hoverTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.logbook.tab.quests"), tr("harbor.ui.logbook.tab.stats")}, tab, amx, amy);
        int bodyY = HarborUi.bodyY(y);

        // pastille d'avancement en haut à droite (badge du kit → largeur mesurée)
        String prog = "📜 " + doneCount() + " / " + Logbook.QUESTS.length;
        int badgeW = HarborLayout.badge(ctx, textRenderer, prog, x + W - HarborLayout.PAD,
                HarborLayout.titleY(bodyY), 17, HarborLayout.GOLD);
        int titleW = W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP;

        if (tab == 0) renderQuests(ctx, x, bodyY, titleW, now, amx, amy);
        else renderStats(ctx, x, bodyY, titleW, now, amx, amy);
        // mot-symbole HARBOR : EN DERNIER (règle projet), encore dans le repère réduit
        MachineSkin.wordmark(ctx, x, y, W);
        ctx.getMatrices().pop();

        // tooltip HORS matrice réduite : pleine taille, dessiné après toutes les
        // cartes (sinon la carte voisine repeint par-dessus le fond du tooltip)
        if (tooltipQuest >= 0) {
            ctx.drawTooltip(textRenderer, t(Logbook.QUESTS[tooltipQuest].desc()), mouseX, mouseY);
            tooltipQuest = -1;
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    /** quête survolée pendant la passe de rendu (tooltip différé hors matrice). */
    private int tooltipQuest = -1;

    // ── OBJECTIFS : « prochain cap » en héros + grille compacte ───────────
    private void renderQuests(DrawContext ctx, int x, int bodyY, int titleW, long now, int mouseX, int mouseY) {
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

        int gridW = W - HarborLayout.PAD * 2;
        int cy = barY + (int) bh + 6;

        // le PROCHAIN CAP : premier objectif non accompli — l'œil sait toujours
        // quoi faire en ouvrant le journal (boucle voyage, pas liste d'épicerie)
        int hero = -1;
        for (int i = 0; i < Logbook.QUESTS.length; i++)
            if ((data.quests() & (1L << i)) == 0) { hero = i; break; }

        float pulse = 0.5f + 0.5f * (float) Math.sin(now / 320.0);
        if (hero >= 0) {
            var q = Logbook.QUESTS[hero];
            int hh = 46;
            // halo + carte jade bombée + anneau doré qui pulse : LA chose à faire
            HarborShaders.rrect(ctx, px0 - 3, cy - 3, gridW + 6, hh + 6, 10,
                    ((int) (40 + pulse * 50) << 24) | 0xFFD060);
            HarborShaders.rrect(ctx, px0, cy, gridW, hh, 10, HERO_STAMP);
            HarborShaders.embossTop(ctx, px0, cy, gridW, hh, 10);
            HarborShaders.outline(ctx, px0, cy, gridW, hh, 4, 1.4f,
                    ((int) (150 + pulse * 105) << 24) | 0xFFD060);

            // icône XL sur pastille
            HarborShaders.rrect(ctx, px0 + 8, cy + 8, 30, 30, 8, 0x2EFFFFFF);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(px0 + 23, cy + 23, 0);
            ctx.getMatrices().scale(1.7f, 1.7f, 1f);
            var icon = t(q.icon());
            ctx.drawText(textRenderer, icon, -textRenderer.getWidth(icon) / 2, -4, 0xFFFFFFFF, false);
            ctx.getMatrices().pop();

            // micro-label doré + nom en gras + description complète
            ctx.drawText(textRenderer, t(tr("harbor.ui.logbook.next")), px0 + 46, cy + 6, REWARD, false);
            String rwd = reward(q);
            int rwdW = textRenderer.getWidth(t(rwd));
            int textW = gridW - 46 - rwdW - HarborLayout.GAP * 2;
            ctx.drawText(textRenderer, HarborUi.bold(t(clip(q.name(), textW))), px0 + 46, cy + 17, CREAM, false);
            ctx.drawText(textRenderer, t(clip(q.desc(), textW)), px0 + 46, cy + 30, ICE, false);
            if (!rwd.isEmpty())
                HarborLayout.right(ctx, textRenderer, rwd, px0 + gridW - 10, cy, hh, REWARD);
            cy += hh + 8;
        } else {
            // tout est accompli : bannière de légende à la place du héros
            int hh = 30;
            HarborShaders.rrect(ctx, px0, cy, gridW, hh, 10, HERO_STAMP);
            HarborShaders.embossTop(ctx, px0, cy, gridW, hh, 10);
            HarborShaders.outline(ctx, px0, cy, gridW, hh, 4, 1.2f, 0xCCFFD060);
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.logbook.all_done")),
                    px0, cy, gridW, hh, REWARD);
            cy += hh + 8;
        }

        // les autres objectifs : grille 2 colonnes de cartes timbre compactes
        final int gut = HarborLayout.GAP, cardH = 30, rowGap = 4;
        int cardW = HarborLayout.colW(gridW, gut, 2);
        int col = 0, rowY = cy;
        for (int i = 0; i < Logbook.QUESTS.length; i++) {
            if (i == hero) continue;
            var q = Logbook.QUESTS[i];
            boolean ok = (data.quests() & (1L << i)) != 0;
            float ease = MathHelper.clamp((now - openedAt - 24L * i) / 200f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int cx = HarborLayout.colX(px0, gridW, gut, 2, col) - (int) ((1 - ease) * 18);

            HarborShaders.rrect(ctx, cx, rowY, cardW, cardH, 8, ok ? CARD_DONE : CARD_STAMP);
            HarborShaders.embossTop(ctx, cx, rowY, cardW, cardH, 8);
            // coche / icône
            HarborShaders.rrect(ctx, cx + 6, rowY + 8, 14, 14, 7,
                    ok ? HarborLayout.GREEN : 0x2EFFFFFF);
            HarborLayout.label(ctx, textRenderer, t(ok ? "✔" : q.icon()), cx + 6, rowY + 8, 14, 14,
                    ok ? HarborLayout.NAVY : ICE_DIM);
            // nom + récompense compacte à droite
            String rwd = reward(q);
            int rwdW = textRenderer.getWidth(t(rwd));
            int textW = cardW - 26 - rwdW - 12;
            ctx.drawText(textRenderer, t(clip(q.name(), textW)), cx + 26, rowY + 11,
                    ok ? DONE : CREAM, false);
            if (!rwd.isEmpty())
                HarborLayout.right(ctx, textRenderer, rwd, cx + cardW - 6, rowY + 3, 24,
                        ok ? REWARD_DIM : REWARD);
            // la description vit en infobulle (les cartes compactes n'ont pas la
            // place) — dessinée en fin de frame, hors matrice réduite
            if (!ok && HarborLayout.hit(mouseX, mouseY, cx, rowY, cardW, cardH))
                tooltipQuest = i;

            if (++col == 2) { col = 0; rowY += cardH + rowGap; }
        }
    }

    /** libellé de récompense d'une quête (clé + émeraudes), compact. */
    private static String reward(Logbook.Quest q) {
        return (q.keys() > 0 ? "🗝" + q.keys() + " " : "")
                + (q.emeralds() > 0 ? "◆" + q.emeralds() : "");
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
            // même material bombé que l'onglet OBJECTIFS (couleur opaque, plus de timbre)
            HarborShaders.rrect(ctx, cx, cy + dy, cardW, cardH, 8, CARD_STAMP);
            HarborShaders.embossTop(ctx, cx, cy + dy, cardW, cardH, 8);
            ctx.drawText(textRenderer, t(stats[i][0]), cx + 10, cy + 12, STAT_ICON, false);
            ctx.drawText(textRenderer, t(clip(stats[i][1], cardW - 38)), cx + 28, cy + 6, ICE, false);
            // valeur numérique : alignée à DROITE de la carte
            HarborLayout.right(ctx, textRenderer, stats[i][2], cx + cardW - 10, cy + 14,
                    HarborLayout.TEXT_H, HarborLayout.GOLD);
        }

        // récompense du jour (dernière ligne, pleine largeur)
        int ry = top + ((stats.length + 1) / 2) * (cardH + HarborLayout.GAP) + 4;
        HarborShaders.rrect(ctx, px0, ry, gridW, 40, 10, HERO_STAMP);   // la prime du jour = mini-héros
        HarborShaders.embossTop(ctx, px0, ry, gridW, 40, 10);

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
