package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Bestiary;
import gg.echelon.harbor.game.SeaRegions;
import gg.echelon.harbor.game.Species;
import gg.echelon.harbor.network.BestiaryActionPayload;
import gg.echelon.harbor.network.BestiaryDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * BESTIAIRE (Phase 5) — DA MÉTAL commune aux écrans de bloc ({@link MachineSkin}),
 * cadre générique (aucun asset dédié « bestiaire » dans la direction). Une
 * COLONNE par région marine ({@link SeaRegions}), listant les {@link Species}
 * de la région (découverte = nom + nombre ; sinon « ??? »), avec le % de
 * complétion et un bouton RÉCLAMER quand la région est complète. Les listes
 * d'espèces DÉFILENT (offset commun aux colonnes). Lit le catalogue Species
 * statique + le payload.
 */
public class BestiaryScreen extends Screen {

    private static final int W = 588, H = 356;
    /** ordre d'affichage des régions (chaîne de progression Voyages). */
    private static final int[] ORDER = SeaRegions.UNLOCK_CHAIN;

    // ── tokens de rendu (encre métal, cf. MachineSkin) ─────────────────────
    private static final int TXT = MachineSkin.CREAM;
    private static final int TXT2 = MachineSkin.CREAM_DIM;
    private static final int TXT3 = MachineSkin.CREAM_FAINT;
    /** hauteur d'une ligne d'espèce (liste dense). */
    private static final int ROW = 13;
    /** pas vertical d'une ligne d'espèce. */
    private static final int PITCH = 15;
    /** hauteur du bouton RÉCLAMER (pied de colonne). */
    private static final int CLAIM_H = 18;

    private BestiaryDataPayload data;
    private long openedAt;
    private boolean captured;

    private final List<int[]> claimZones = new ArrayList<>();   // {x,y,w,h, region}

    // défilement commun des listes d'espèces (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public BestiaryScreen(BestiaryDataPayload data) {
        super(Text.translatable("harbor.ui.bestiary.title"));
        this.data = data;
    }

    public void update(BestiaryDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
    private int py() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.bestiary.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.bestiary.headline"), contentW - 200, TXT);
        int[] tot = totals();
        HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.bestiary.total", tot[0], tot[1]),
                x + W - pad, bodyY + 10, 17, HarborLayout.GOLD);

        renderColumns(ctx, x + pad, HarborLayout.contentY(bodyY), y + H - 14, contentW,
                mouseX, mouseY);
        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    private void renderColumns(DrawContext ctx, int gx, int top, int bottom, int totalW,
                               int mouseX, int mouseY) {
        claimZones.clear();
        int n = ORDER.length, gut = HarborLayout.GAP;
        int colW = HarborLayout.colW(totalW, gut, n);
        int colH = bottom - top;

        // fenêtre de défilement des listes d'espèces (identique dans chaque colonne)
        int listTop = top + 22;
        int listBottom = top + colH - 52;
        viewH = Math.max(0, listBottom - listTop);

        // hauteur de contenu = la plus longue liste de région
        int maxRows = 0;
        for (int region : ORDER) maxRows = Math.max(maxRows, countOf(region));
        contentH = Math.max(0, maxRows * PITCH - (PITCH - ROW));

        // défilement lissé + clamp (patron WikiScreen)
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        for (int c = 0; c < n; c++) {
            int region = ORDER[c];
            int cx = HarborLayout.colX(gx, totalW, gut, n, c);
            int accent = (SeaRegions.COLORS[region] & 0xFFFFFF) | 0xFF000000;

            // conteneur métal creusé + bandeau de région (identité couleur conservée)
            MachineSkin.well(ctx, cx, top, colW, colH, 8);
            HarborShaders.rrect(ctx, cx, top, colW, 16, 5, (accent & 0x66FFFFFF));
            ctx.drawText(textRenderer, t(clip(
                            Text.translatable(SeaRegions.nameKey(region)).getString(), colW - 12)),
                    cx + 6, top + 4, TXT, false);

            // ── espèces de la région (liste défilable) ─────────────────────
            int got = 0, total = 0, i = 0;
            ctx.enableScissor(cx + 1, listTop, cx + colW - 1, listBottom);
            for (Species s : Species.values()) {
                if (Bestiary.regionOf(s) != region) continue;
                total++;
                boolean disc = data.counts().length > s.ordinal() && data.counts()[s.ordinal()] > 0;
                if (disc) got++;
                int ry = listTop - off + i * PITCH;
                i++;
                if (ry + ROW < listTop || ry > listBottom) continue;
                HarborLayout.rowBg(ctx, cx + 4, ry, colW - 8, ROW, false, false);
                String label = disc
                        ? clip(tr(s.nameKey()), colW - 40) + " ×" + data.counts()[s.ordinal()]
                        : tr("harbor.ui.bestiary.unknown");
                HarborLayout.left(ctx, textRenderer, t(clip(label, colW - 16)),
                        cx + 8, ry, ROW, disc ? TXT2 : TXT3);
            }
            ctx.disableScissor();
            if (total == 0) {
                HarborLayout.left(ctx, textRenderer, t(clip(tr("harbor.ui.bestiary.empty_region"),
                        colW - 12)), cx + 8, listTop, ROW, TXT3);
            }
            // même piste dans toutes les colonnes (l'offset est commun)
            HarborLayout.scrollbar(ctx, cx + colW - 5, listTop, viewH, contentH, viewH, off);

            // ── pied : compteur + jauge de complétion ─────────────────────
            float frac = total == 0 ? 1f : got / (float) total;
            int bx = cx + 6, bw = colW - 12;
            int gaugeY = top + colH - 36;
            HarborLayout.right(ctx, textRenderer, got + "/" + total, bx + bw, gaugeY - 13,
                    HarborLayout.TEXT_H, TXT2);
            HarborShaders.rrect(ctx, bx, gaugeY, bw, 4, 2, HarborLayout.SLOT_BG);
            HarborShaders.embossInset(ctx, bx, gaugeY, bw, 4, 2);
            if (frac > 0) HarborShaders.rrect(ctx, bx, gaugeY, bw * frac, 4, 2, HarborLayout.GREEN);

            // ── bouton réclamer (désactivé tant que la région est incomplète) ──
            boolean complete = total > 0 && got >= total;
            boolean claimed = (data.claimedMask() & (1 << region)) != 0;
            int cby = top + colH - 8 - CLAIM_H;
            if (claimed) {
                HarborLayout.label(ctx, textRenderer, t("✓ " + tr("harbor.ui.bestiary.claimed")),
                        bx, cby, bw, CLAIM_H, HarborLayout.GREEN);
            } else {
                boolean hover = HarborLayout.hit(mouseX, mouseY, bx, cby, bw, CLAIM_H);
                HarborLayout.button(ctx, textRenderer, bx, cby, bw, CLAIM_H,
                        tr("harbor.ui.bestiary.claim"), hover, complete, YELLOW);
                if (complete) claimZones.add(new int[]{bx, cby, bw, CLAIM_H, region});
            }
        }
    }

    /** nombre d'espèces catalogue d'une région (pour mesurer la hauteur de liste). */
    private static int countOf(int region) {
        int n = 0;
        for (Species s : Species.values()) if (Bestiary.regionOf(s) == region) n++;
        return n;
    }

    private int[] totals() {
        int got = 0, total = 0;
        for (Species s : Species.values()) {
            total++;
            if (data.counts().length > s.ordinal() && data.counts()[s.ordinal()] > 0) got++;
        }
        return new int[]{got, total};
    }

    /**
     * PERF : la boucle retirait UN caractère à la fois, en reconstruisant à
     * chaque itération un {@code Text} + un {@code Style} + une {@code String}
     * et en remesurant toute la chaîne → O(n²) allocations et mesures, PAR
     * FRAME, pour chaque libellé tronqué. Recherche dichotomique : même
     * résultat exact (mêmes métriques, même fonte custom via {@code t()}), en
     * O(log n) mesures.
     */
    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        int lo = 1, hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (textRenderer.getWidth(t(s.substring(0, mid) + "…")) <= maxW) lo = mid;
            else hi = mid - 1;
        }
        return s.substring(0, lo) + "…";
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : claimZones) {
            if (HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) {
                ClientPlayNetworking.send(new BestiaryActionPayload((byte) 1, z[4]));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 24f, 0,
                Math.max(0, contentH - viewH));
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
