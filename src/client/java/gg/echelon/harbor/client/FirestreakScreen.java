package gg.echelon.harbor.client;

import gg.echelon.harbor.network.FirestreakDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /firestreak — cadre métal {@link MachineSkin} (pas d'asset dédié « firestreak »
 * dans {@code HarborAsset/} pour le CADRE englobant — seule la grande barre a
 * son propre asset {@code firestreak/bar.png}, géré par {@link FirestreakBar}
 * et inchangé ici), puis les 9 jours du cycle avec leur récompense et leur état
 * (passé / aujourd'hui / à venir).
 *
 * <p>Tout vient du serveur ({@link FirestreakDataPayload}) : le jour dans le
 * cycle, le barème palier par palier, et {@code resetMs} — le temps restant
 * avant la bascule de 5 h du matin, calculé serveur pour que le fuseau du
 * client ne puisse pas mentir. <b>Aucune décision côté client.</b></p>
 *
 * <p>Rien à voir avec la série de VOTES ({@link VoteScreen}) : deux systèmes
 * distincts.</p>
 *
 * <p>Rendu : cadre → {@code ctx.draw()} → textures (barre) → {@code ctx.draw()}
 * → formes → {@code ctx.draw()} → texte ; mot-symbole en dernier. Les libellés
 * sont préparés dans {@link #rebuild()} et le décompte n'est re-formaté qu'une
 * fois par seconde — zéro allocation par frame.</p>
 */
public class FirestreakScreen extends Screen {

    private static final int W = 400;
    private static final int ROW_GAP = 6;
    private static final int ROW_H = 26;

    /** accent chaud du feu, pour ce dossier uniquement (le reste reste CYAN). */
    private static final int EMBER = 0xFFF2712A;
    private static final int EMBER_PALE = 0xFFFFC24D;

    private FirestreakDataPayload data;

    // libellés préparés
    private String[] dayNames = new String[0];
    private String[] rewards = new String[0];
    private int[] state = new int[0];        // 0 passé · 1 aujourd'hui · 2 à venir
    private String headBadge = "", streakLine = "", bestLine = "", resetLine = "";
    private long lastSecond = -1;
    private long openedAt;
    /** horodatage de RÉCEPTION du payload — origine du décompte, distincte de
     *  {@link #openedAt} que {@code init()} remet à zéro à chaque redimensionnement. */
    private long dataAt;
    private boolean captured;

    public FirestreakScreen(FirestreakDataPayload payload) {
        super(Text.translatable("harbor.ui.firestreak.title"));
        this.data = payload;
        this.dataAt = Util.getMeasuringTimeMs();
        rebuild();
    }

    public void update(FirestreakDataPayload payload) {
        this.data = payload;
        this.dataAt = Util.getMeasuringTimeMs();     // nouveau resetMs → nouvelle origine
        lastSecond = -1;
        rebuild();
    }

    /** longueur du cycle = nombre de paliers envoyés par le serveur. */
    public static int cycleLen(FirestreakDataPayload p) {
        return p == null ? 0 : Math.max(1, p.days().size());
    }

    // ── préparation des libellés ────────────────────────────────────────

    private void rebuild() {
        List<FirestreakDataPayload.Day> days = data.days();
        int n = days.size();
        if (dayNames.length != n) {
            dayNames = new String[n];
            rewards = new String[n];
            state = new int[n];
        }
        int cur = data.cycleDay();
        for (int i = 0; i < n; i++) {
            FirestreakDataPayload.Day d = days.get(i);
            dayNames[i] = tr("harbor.ui.firestreak.day", d.day());
            rewards[i] = rewardLine(d);
            state[i] = d.day() < cur ? 0 : (d.day() == cur ? 1 : 2);
        }
        headBadge = tr("harbor.ui.firestreak.badge", data.streak());
        streakLine = tr("harbor.ui.firestreak.streak", data.cycleDay(), n);
        bestLine = tr("harbor.ui.firestreak.best", data.best(), data.totalDays());
        refreshReset();
    }

    /** « 🪙 900  ·  🎟 400 XP  ·  📦 2  ·  ✦ 50 » — bâti une seule fois. */
    private static String rewardLine(FirestreakDataPayload.Day d) {
        StringBuilder b = new StringBuilder();
        if (d.gold() > 0) b.append("🪙 ").append(d.gold());
        if (d.xp() > 0) b.append(b.isEmpty() ? "" : "  ·  ").append("🎟 ").append(d.xp()).append(" XP");
        if (d.keys() > 0) b.append(b.isEmpty() ? "" : "  ·  ").append("📦 ").append(d.keys());
        if (d.coinz() > 0) b.append(b.isEmpty() ? "" : "  ·  ").append("✦ ").append(d.coinz());
        return b.toString();
    }

    private void refreshReset() {
        // resetMs est daté du moment de l'envoi : on retranche l'âge du payload
        long left = data.resetMs() - (Util.getMeasuringTimeMs() - dataAt);
        resetLine = data.claimedToday()
                ? tr("harbor.ui.firestreak.next", fmtLeft(left))
                : tr("harbor.ui.firestreak.pending");
    }

    /** « 2 h 14 » / « 47 min » / « 30 s ». */
    private static String fmtLeft(long ms) {
        long s = Math.max(0L, ms) / 1000L;
        if (s >= 3600L) return (s / 3600L) + " h " + String.format("%02d", (s % 3600L) / 60L);
        if (s >= 60L) return (s / 60L) + " min";
        return s + " s";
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
        // NO-OP : fond peint en tête de render()
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();

        long sec = now / 1000L;
        if (sec != lastSecond) { lastSecond = sec; refreshReset(); }

        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);

        int n = dayNames.length;
        int barW = W - HarborLayout.PAD * 2;
        int barH = FirestreakBar.present() ? FirestreakBar.heightFor(barW) : 0;
        int bodyTop = HarborLayout.TITLE_BLOCK + HarborLayout.TEXT_H + HarborLayout.GAP * 2;
        int h = MachineSkin.TAB_H + bodyTop + barH + HarborLayout.GAP * 2
                + n * (ROW_H + ROW_GAP) + HarborLayout.PAD + 20;
        int x = width / 2 - W / 2;
        // le cadre descend du demi-débord réservé au mot-symbole (cf. VoteScreen)
        int over = MachineSkin.wordOverhang(W);
        int y = Math.max(over + 2, height / 2 - h / 2 + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, h,
                new String[]{tr("harbor.ui.firestreak.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;

        // ── PASSE TEXTURES : la grande barre ──
        int barX = x + HarborLayout.PAD;
        int barY = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        float frac = n <= 0 ? 0f : data.cycleDay() / (float) n;
        FirestreakBar.draw(ctx, barX, barY, barW, frac, 1f);
        ctx.draw();

        // ── PASSE FORMES : les lignes de jours ──
        int rowsTop = barY + barH + HarborLayout.GAP * 2;
        final int rw = barW;
        for (int i = 0; i < n; i++) {
            int ry = rowsTop + i * (ROW_H + ROW_GAP);
            HarborShaders.rrect(ctx, barX, ry, rw, ROW_H, HarborLayout.RADIUS,
                    state[i] == 1 ? 0x55F2712A : HarborLayout.SLOT_BG);
            if (state[i] == 1)
                HarborShaders.embossTop(ctx, barX, ry, rw, ROW_H, HarborLayout.RADIUS);
            // repère de section coloré à gauche de la ligne (état passé/jour/à venir)
            HarborShaders.rrect(ctx, barX + 4, ry + 5, 3, ROW_H - 10, 1.5f,
                    state[i] == 0 ? HarborLayout.GREEN : state[i] == 1 ? EMBER : 0x33FFFFFF);
        }
        ctx.draw();

        // ── PASSE TEXTE ──
        int badgeW = HarborLayout.badge(ctx, textRenderer, headBadge,
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.firestreak.headline"),
                W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP, CREAM);
        ctx.drawText(textRenderer, t(streakLine), x + HarborLayout.PAD, descY, EMBER_PALE, false);
        int bw = textRenderer.getWidth(t(bestLine));
        ctx.drawText(textRenderer, t(bestLine), x + W - HarborLayout.PAD - bw, descY,
                MachineSkin.CREAM_FAINT, false);

        for (int i = 0; i < n; i++) {
            int ry = rowsTop + i * (ROW_H + ROW_GAP);
            int ty = ry + (ROW_H - textRenderer.fontHeight) / 2;
            int nameCol = switch (state[i]) {
                case 0 -> MachineSkin.CREAM_FAINT;  // déjà encaissé
                case 1 -> EMBER_PALE;               // aujourd'hui
                default -> CREAM;                   // à venir
            };
            String prefix = state[i] == 1 ? "🔥 " : state[i] == 0 ? "✔ " : "";
            int rewCol = state[i] == 0 ? MachineSkin.CREAM_FAINT
                    : (i == n - 1 ? HarborLayout.GOLD : MachineSkin.CREAM_DIM);
            ctx.drawText(textRenderer, t(prefix + dayNames[i]), barX + 14, ty, nameCol, false);
            int rww = textRenderer.getWidth(t(rewards[i]));
            ctx.drawText(textRenderer, t(rewards[i]), barX + rw - 12 - rww, ty, rewCol, false);
        }

        int rl = textRenderer.getWidth(t(resetLine));
        ctx.drawText(textRenderer, t(resetLine), x + W / 2 - rl / 2,
                rowsTop + n * (ROW_H + ROW_GAP) + 4, EMBER, false);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
