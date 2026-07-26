package gg.echelon.harbor.client;

import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.game.Reputation;
import gg.echelon.harbor.network.HullActionPayload;
import gg.echelon.harbor.network.HullDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * PALIERS DE COQUE (Phase 3) — dossier bleu royal plein écran (DA Harbor, patron
 * {@link VoyagesScreen}). À gauche : les paliers en liste DÉFILABLE (actuel /
 * acquis / verrouillés) avec leurs 4 stats. À droite : le panneau d'AMÉLIORATION du
 * palier suivant (deltas, coût CoinZ, gate réputation, bouton). En haut : la barre
 * de progression du palier. Écran présentateur ; autorité serveur sur l'achat.
 */
public class HullScreen extends Screen {

    private static final int W = 528, H = 316;

    // ── tokens de rendu (charte Harbor) ────────────────────────────────────
    private static final int TXT = HarborLayout.CREAM;
    private static final int TXT2 = HarborLayout.PALE;
    private static final int TXT3 = HarborLayout.SUBTLE;
    private static final int GUT = 14;
    /** accent d'un palier encore VERROUILLÉ (ardoise éteinte). */
    private static final int LOCKED = 0xFF445E66;

    private HullDataPayload data;
    private long openedAt;
    private boolean captured;

    private int[] upgradeZone;   // {x,y,w,h}

    // défilement de la liste des paliers (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public HullScreen(HullDataPayload data) {
        super(Text.translatable("harbor.ui.hull.title"));
        this.data = data;
    }

    public void update(HullDataPayload d) { this.data = d; }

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
                new String[]{tr("harbor.ui.hull.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // solde CoinZ (pastille haut-droite)
        HarborLayout.badge(ctx, textRenderer, "⛃ " + CoinZ.format(data.balance()),
                x + W - pad, bodyY + 10, 17, HarborLayout.GOLD);

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.hull.headline"), contentW - 150, CREAM);

        int top = HarborLayout.contentY(bodyY);
        int colW = HarborLayout.colW(contentW, GUT, 2);
        int leftX = HarborLayout.colX(x + pad, contentW, GUT, 2, 0);
        int rightX = HarborLayout.colX(x + pad, contentW, GUT, 2, 1);

        // barre de progression du palier, en tête de la colonne gauche
        renderProgress(ctx, leftX, top + 4, colW);

        int listY = top + 20;
        int listBottom = y + H - 14;
        renderTiers(ctx, leftX, listY, listBottom, colW, mouseX, mouseY);
        renderUpgradePanel(ctx, rightX, listY, listBottom, colW, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ barre de progression du palier actuel ═════════════════════════════
    private void renderProgress(DrawContext ctx, int x, int y, int w) {
        String lbl = tr("harbor.ui.hull.progress", data.level(), data.maxLevel());
        int lw = textRenderer.getWidth(t(lbl));
        int bw = Math.max(20, w - lw - HarborLayout.GAP);
        float frac = MathHelper.clamp((data.level() - 1) / (float) Math.max(1, data.maxLevel() - 1), 0f, 1f);
        HarborShaders.rrect(ctx, x, y, bw, 5, 2.5f, HarborLayout.SLOT_BG);
        HarborShaders.embossInset(ctx, x, y, bw, 5, 2.5f);
        if (frac > 0) HarborShaders.rrect(ctx, x, y, bw * frac, 5, 2.5f, CYAN);
        HarborLayout.right(ctx, textRenderer, lbl, x + w, y - 3, HarborLayout.TEXT_H, TXT3);
    }

    // ══ colonne PALIERS (défilable) ═══════════════════════════════════════
    private void renderTiers(DrawContext ctx, int ox, int listY, int bottom, int ow,
                             int mouseX, int mouseY) {
        int max = data.maxLevel();
        int rowH = HarborLayout.ROW_H, pitch = rowH + HarborLayout.GAP;
        viewH = bottom - listY;
        contentH = Math.max(0, max * pitch - HarborLayout.GAP);

        // défilement lissé + clamp (patron WikiScreen)
        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        ctx.enableScissor(ox - 2, listY, ox + ow + 2, bottom);
        for (int i = 0; i < max; i++) {
            int lvl = i + 1;
            int cy = listY - off + i * pitch;
            if (cy + rowH < listY || cy > bottom) continue;
            boolean cur = lvl == data.level();
            boolean done = lvl < data.level();
            int accent = cur ? CYAN : done ? TEAL : LOCKED;

            // la ligne ACTUELLE est « sélectionnée », les paliers acquis prennent
            // le voile clair (pas de survol : la liste n'est pas cliquable)
            HarborLayout.rowBg(ctx, ox, cy, ow, rowH, cur, done);
            HarborShaders.rrect(ctx, ox + 7, cy + 6, 3, rowH - 12, 2, accent);

            int tx = ox + 16, rx = ox + ow - 10;
            // libellé palier + pastille « actuel » / ✓
            ctx.drawText(textRenderer, t(tr("harbor.ui.hull.tier", lvl)), tx, cy + 5,
                    (done || cur) ? TXT : TXT3, false);
            if (cur) {
                HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.hull.current"),
                        rx, cy + 4, 13, TXT2);
            } else if (done) {
                HarborLayout.right(ctx, textRenderer, "✓", rx, cy + 4,
                        HarborLayout.TEXT_H, HarborLayout.GREEN);
            }

            // 4 mini-stats sur une ligne (tronquées à la colonne)
            String stats = "⛵ " + data.sailPct()[i] + "%   📦 " + data.cargoCap()[i]
                    + "   📡 " + data.sonar()[i] + "   ⚙ " + data.cannon()[i];
            ctx.drawText(textRenderer, t(clip(stats, ow - 26)), tx, cy + rowH - 13,
                    (done || cur) ? TXT2 : TXT3, false);
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, ox + ow + 4, listY, viewH, contentH, viewH, off);
    }

    // ══ panneau AMÉLIORATION (palier suivant) ═════════════════════════════
    private void renderUpgradePanel(DrawContext ctx, int ax, int ay, int bottom, int aw,
                                    int mouseX, int mouseY) {
        upgradeZone = null;
        int ah = bottom - ay;
        HarborShaders.shadow(ctx, ax + 1, ay + 3, aw - 2, ah - 2, HarborLayout.RADIUS, 6f, 0x3317242A);
        HarborShaders.rrect(ctx, ax, ay, aw, ah, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, ax, ay, aw, ah, HarborLayout.RADIUS);

        int cur = data.level(), max = data.maxLevel();
        HarborLayout.sectionHeader(ctx, textRenderer, ax + 14, ay + 10, tr("harbor.ui.hull.upgrade_hdr"));

        if (cur >= max) {
            HarborLayout.label(ctx, textRenderer, t("⚓ " + tr("harbor.ui.hull.max")),
                    ax, ay + ah / 2 - 6, aw, 12, HarborLayout.GOLD);
            return;
        }

        int next = cur + 1, ni = next - 1, ci = cur - 1;
        int ix = ax + 14, iy = ay + 30, rowW = aw - 28;
        // deltas des 4 stats (courant → suivant)
        iy = deltaRow(ctx, ix, iy, rowW, "⛵ " + tr("harbor.ui.hull.stat.sail"),
                data.sailPct()[ci] + "%", data.sailPct()[ni] + "%");
        iy = deltaRow(ctx, ix, iy, rowW, "📦 " + tr("harbor.ui.hull.stat.cargo"),
                String.valueOf(data.cargoCap()[ci]), String.valueOf(data.cargoCap()[ni]));
        iy = deltaRow(ctx, ix, iy, rowW, "📡 " + tr("harbor.ui.hull.stat.sonar"),
                data.sonar()[ci] + "m", data.sonar()[ni] + "m");
        iy = deltaRow(ctx, ix, iy, rowW, "⚙ " + tr("harbor.ui.hull.stat.cannon"),
                String.valueOf(data.cannon()[ci]), String.valueOf(data.cannon()[ni]));

        // coût + gate réputation
        int cost = data.upgradeCost()[ci];
        int needTier = data.reqTier()[ci];   // tier requis pour atteindre `next`
        boolean okRep = data.bestTier() >= needTier;
        boolean okCoin = data.balance() >= cost;

        iy += 4;
        ctx.drawText(textRenderer, t(tr("harbor.ui.hull.cost")), ix, iy, TXT2, false);
        HarborLayout.right(ctx, textRenderer, CoinZ.format(cost) + " ⛃", ix + rowW, iy - 1,
                HarborLayout.TEXT_H, okCoin ? HarborLayout.GOLD : RED);
        iy += 13;
        if (needTier > 0) {
            ctx.drawText(textRenderer, t("⚑ " + clip(tr(Reputation.tierKey(needTier)), rowW - 12)),
                    ix, iy, okRep ? HarborLayout.GREEN : RED, false);
            iy += 13;
        }

        // bouton améliorer (état désactivé porté par le kit si gate/fonds KO)
        boolean can = okRep && okCoin;
        int bw = aw - 28, bx = ax + 14, by = ay + ah - 14 - HarborLayout.BTN_H;
        boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, HarborLayout.BTN_H);
        String label = !okRep ? tr("harbor.ui.hull.locked", tr(Reputation.tierKey(needTier)))
                : tr("harbor.ui.hull.next", next);
        HarborLayout.button(ctx, textRenderer, bx, by, bw, HarborLayout.BTN_H, label, hover, can, CYAN);
        if (can) upgradeZone = new int[]{bx, by, bw, HarborLayout.BTN_H};
    }

    /** ligne « libellé : courant → suivant » (le suivant en vert s'il augmente).
     *  {@code rowW} = largeur de contenu ; la flèche est calée à droite. */
    private int deltaRow(DrawContext ctx, int x, int y, int rowW, String label, String from, String to) {
        String arrow = from + " → " + to;
        int aw = textRenderer.getWidth(t(arrow));
        ctx.drawText(textRenderer, t(clip(label, rowW - aw - 8)), x, y, TXT2, false);
        boolean up = !from.equals(to);
        HarborLayout.right(ctx, textRenderer, arrow, x + rowW, y - 1, HarborLayout.TEXT_H,
                up ? HarborLayout.GREEN : TXT3);
        return y + 14;
    }

    /** tronque à la largeur mesurée (anti-débordement des libellés variables). */
    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ══ interactions ═══════════════════════════════════════════════════════
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (upgradeZone != null && HarborLayout.hit(mx, my, upgradeZone[0], upgradeZone[1], upgradeZone[2], upgradeZone[3])) {
            ClientPlayNetworking.send(new HullActionPayload((byte) 1));
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
            return true;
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
