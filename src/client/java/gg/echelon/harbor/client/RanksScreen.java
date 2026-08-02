package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Ranks;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /rang v3 — PLEIN ÉCRAN, style de l'arbre de quêtes, UNE seule vue (les deux
 * onglets fusionnés — demande patron : « facile à comprendre, plus grand ») :
 *
 * <ul>
 *   <li>à GAUCHE : ton rang, en très grand — médaillon, nom, la barre vers le
 *       suivant et tes avantages en toutes lettres ;</li>
 *   <li>à DROITE : l'échelle complète, les 8 rangs les uns sous les autres —
 *       déverrouillés en couleur, verrouillés éteints, le courant surligné
 *       crème avec sa progression.</li>
 * </ul>
 *
 * <p>Un joueur comprend en 3 secondes : « je suis LÀ, il me reste X heures
 * pour le suivant, et voilà ce que chaque rang donne ».</p>
 */
public class RanksScreen extends Screen {

    // ── encres (palette commune des écrans plein écran) ───────────────────
    private static final int VEIL   = 0xE0081512;
    private static final int CARD   = 0xF014302A;
    private static final int EDGE   = 0xFF3E7A68;
    private static final int INK    = 0xFFCFF5E4;
    private static final int SOFT   = 0xB3CFF5E4;
    private static final int MINT   = 0xFF5AE68C;
    private static final int GOLD   = 0xFFF2B33D;
    private static final int CREAM  = 0xFFF2E9DA;
    private static final int CREAM_INK = 0xFF17130E;
    private static final int LOCKED = 0xFF22343C;
    private static final int LOCK_ICON = 0x66FFFFFF;
    private static final int SHADOW = 0x8C05100D;

    private final long ticks;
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

    private int idx() {
        double hours = ticks / 72000.0;
        int idx = 0;
        for (int i = 0; i < Ranks.RANKS.length; i++) if (hours >= Ranks.RANKS[i].hours()) idx = i;
        return idx;
    }

    /** médaillon : disque coloré + ombre + icône (cadenas si verrouillé). */
    private void medallion(DrawContext ctx, float cx, float cy, float r, Ranks.Rank rank,
                           boolean unlocked, float pulse) {
        int col = unlocked ? 0xFF000000 | rank.color() : LOCKED;
        HarborShaders.rrect(ctx, cx - r, cy - r + 2, r * 2, r * 2, r, SHADOW);
        HarborShaders.rrect(ctx, cx - r, cy - r, r * 2, r * 2, r, col, 0, 0, 0.08f);
        if (pulse > 0) {
            HarborShaders.outline(ctx, cx - r - 3, cy - r - 3, r * 2 + 6, r * 2 + 6,
                    r + 3, 1.6f, ((int) (0x90 * pulse) << 24) | (unlocked ? rank.color() & 0xFFFFFF : 0x5AE68C));
        }
        ctx.draw();
        var icon = t(unlocked ? rank.icon() : "🔒");
        ctx.drawText(textRenderer, icon, (int) (cx - textRenderer.getWidth(icon) / 2f),
                (int) (cy - 4), unlocked ? CREAM_INK : LOCK_ICON, false);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 220f, 0f, 1f);
        FrostedBackground.draw(ctx, width, height);
        ctx.fill(0, 0, width, height, ((int) (open * ((VEIL >>> 24) & 0xFF)) << 24) | (VEIL & 0xFFFFFF));

        double hours = ticks / 72000.0;
        int cur = idx();
        var r = Ranks.RANKS[cur];

        // ── en-tête ──
        int pad = Math.max(18, width / 22);
        int hy = Math.max(14, height / 12);
        ctx.drawText(textRenderer, HarborUi.big("MON RANG"), pad, hy, INK, false);
        ctx.drawText(textRenderer, t("Le temps en mer paie — chaque heure te rapproche du rang suivant."),
                pad, hy + 14, SOFT, false);
        ctx.fill(pad, hy + 26, pad + 120, hy + 27, EDGE);
        // badge heures, en haut à droite
        String hTxt = tr("harbor.ui.ranks.hours_at_sea", String.format("%.1f", hours));
        int bw0 = textRenderer.getWidth(t(hTxt)) + 20;
        HarborShaders.rrect(ctx, width - pad - bw0, hy - 2, bw0, 18, 9f, CARD);
        HarborShaders.outline(ctx, width - pad - bw0, hy - 2, bw0, 18, 9f, 1.4f, GOLD);
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t(hTxt), width - pad - bw0, hy - 2, bw0, 18, GOLD);

        // ── COLONNE GAUCHE : ton rang, EN GRAND ──
        int leftW = MathHelper.clamp(width * 2 / 5, 190, 300);
        int ly = hy + 44;
        int lh = height - ly - pad;
        HarborLayout.panel(ctx, pad, ly, leftW, lh);
        ctx.draw();

        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.003);
        float mcx = pad + leftW / 2f, mcy = ly + 58;
        medallion(ctx, mcx, mcy, 40, r, true, pulse);
        var name = HarborUi.big(r.name());
        ctx.drawText(textRenderer, name, (int) (mcx - textRenderer.getWidth(name) / 2f),
                (int) (mcy + 52), 0xFF000000 | r.color(), false);

        int iy = (int) mcy + 74;
        if (cur < Ranks.RANKS.length - 1) {
            var next = Ranks.RANKS[cur + 1];
            float p = MathHelper.clamp((float) ((hours - r.hours()) / (double) (next.hours() - r.hours())), 0f, 1f);
            ctx.drawText(textRenderer, t("PROCHAIN RANG"), pad + 14, iy, SOFT, false);
            ctx.drawText(textRenderer, HarborUi.bold(t(next.icon() + " " + next.name())),
                    pad + 14, iy + 12, 0xFF000000 | next.color(), false);
            // grande barre + pourcentage écrit en clair
            float bw = leftW - 28, bh = 12;
            HarborShaders.rrect(ctx, pad + 14, iy + 28, bw, bh, bh / 2f, 0x6605100D);
            if (p > 0) HarborShaders.rrect(ctx, pad + 14, iy + 28, Math.max(bh, bw * p), bh, bh / 2f,
                    0xFF000000 | next.color());
            ctx.draw();
            String pct = (int) (p * 100) + " %";
            ctx.drawText(textRenderer, t(pct), (int) (pad + 14 + bw / 2 - textRenderer.getWidth(t(pct)) / 2f),
                    iy + 30, INK, false);
            ctx.drawText(textRenderer, t("Encore " + String.format("%.1f", Math.max(0, next.hours() - hours))
                    + " h de jeu"), pad + 14, iy + 46, GOLD, false);
            iy += 66;
        } else {
            ctx.drawText(textRenderer, HarborUi.bold(t("RANG MAXIMAL ATTEINT")), pad + 14, iy + 6, MINT, false);
            iy += 28;
        }

        ctx.drawText(textRenderer, t("TES AVANTAGES"), pad + 14, iy, SOFT, false);
        String[] perks = {
                "❤ +" + (cur / 2) + " cœur" + (cur / 2 > 1 ? "s" : "") + " en mer",
                "◆ +" + (cur * 5) + " % sur tes ventes",
                r.icon() + " Le pavillon « " + r.name() + " » devant ton nom",
        };
        for (int k = 0; k < perks.length; k++) {
            ctx.drawText(textRenderer, t(perks[k]), pad + 14, iy + 14 + k * 13, INK, false);
        }

        // ── COLONNE DROITE : l'échelle des 8 rangs ──
        int rx = pad + leftW + 16;
        int rw = width - pad - rx;
        int pitch = MathHelper.clamp((height - ly - pad - 8) / Ranks.RANKS.length, 26, 44);
        int rowH = pitch - 4;
        ctx.drawText(textRenderer, t("L'ÉCHELLE DU PORT"), rx + 2, ly - 12, SOFT, false);

        for (int i = 0; i < Ranks.RANKS.length; i++) {
            var rk = Ranks.RANKS[i];
            boolean unlocked = i <= cur, current = i == cur;
            float rowEase = MathHelper.clamp((now - openedAt - 35L * i) / 220f, 0f, 1f);
            rowEase = 1 - (1 - rowEase) * (1 - rowEase);
            int ex = rx + (int) ((1 - rowEase) * 40);
            int ey = ly + i * pitch;

            if (current) {
                HarborShaders.rrect(ctx, ex + 2, ey + 3, rw, rowH, 9f, SHADOW);
                HarborShaders.rrect(ctx, ex, ey, rw, rowH, 9f, CREAM);
                HarborShaders.outline(ctx, ex, ey, rw, rowH, 9f, 2f, GOLD);
            } else {
                HarborShaders.rrect(ctx, ex, ey, rw, rowH, 9f, unlocked ? CARD : 0x8014302A);
                HarborShaders.outline(ctx, ex, ey, rw, rowH, 9f, 1.2f, unlocked ? EDGE : 0x553E7A68);
            }
            medallion(ctx, ex + 18, ey + rowH / 2f, Math.min(11, rowH / 2f - 2), rk, unlocked,
                    current ? pulse : 0f);

            int nameInk = current ? CREAM_INK : unlocked ? 0xFF000000 | rk.color() : 0x66AFC4D6;
            ctx.drawText(textRenderer, HarborUi.bold(t(rk.name())), ex + 36, ey + 4, nameInk, false);
            ctx.drawText(textRenderer, t(current ? "Tu es ici" : rk.hours() + " h de jeu"), ex + 36,
                    ey + rowH - 12, current ? 0xB317130E : (unlocked ? SOFT : 0x5AAFC4D6), false);

            // bonus du rang, alignés à droite et écrits simplement
            String bonus = (i / 2 > 0 ? "+" + (i / 2) + "❤  " : "") + "+" + (i * 5) + "% ventes";
            int bx = ex + rw - textRenderer.getWidth(t(bonus)) - 12;
            ctx.drawText(textRenderer, t(bonus), bx, ey + (rowH - 8) / 2 + 1,
                    current ? 0xFF6A5A32 : unlocked ? 0xFF9BE8A7 : 0x5AAFC4D6, false);

            // mini-barre de progression DANS la ligne courante
            if (current && i < Ranks.RANKS.length - 1) {
                var next = Ranks.RANKS[i + 1];
                float p = MathHelper.clamp((float) ((hours - rk.hours()) / (double) (next.hours() - rk.hours())), 0f, 1f);
                float gw = Math.min(110, rw * 0.3f), gh = 5;
                float gx = ex + rw - gw - 12;
                HarborShaders.rrect(ctx, gx, ey + rowH - 11, gw, gh, gh / 2f, 0x3010181E);
                HarborShaders.rrect(ctx, gx, ey + rowH - 11, Math.max(gh, gw * p), gh, gh / 2f, GOLD);
            }
        }
        ctx.draw();

        // pied de page
        ctx.drawText(textRenderer, t("Échap — retour"), pad, height - 14,
                (((int) (open * 0x66)) << 24) | 0xCFF5E4, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
