package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.game.Reputation;
import gg.echelon.harbor.network.HullActionPayload;
import gg.echelon.harbor.network.HullDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * PALIERS DE COQUE (Phase 3) — panneau {@code RaftUi/raftguiempty.png} : asset
 * DÉDIÉ, la coque étant directement liée au radeau du joueur ({@link RaftScreen}
 * consomme déjà ces mêmes textures pour l'équipage — même famille visuelle pour
 * les deux écrans /raft). Cadre + plaques {@code raftshadow.png} + boutons
 * texturés {@code raftbutton*.png}, logo « RAFT » blité EN DERNIER (débord
 * réservé au-dessus du cadre, même principe que {@link MachineSkin#wordmark}).
 *
 * <p>À gauche : les paliers en liste DÉFILABLE (actuel / acquis / verrouillés)
 * avec leurs 4 stats. À droite : le panneau d'AMÉLIORATION du palier suivant
 * (deltas, coût CoinZ, gate réputation, bouton). En haut : la barre de
 * progression du palier. Écran présentateur ; autorité serveur sur l'achat.</p>
 */
public class HullScreen extends Screen {

    // ── assets RaftUi (mêmes fichiers que RaftScreen — cadre sans logo séparé
    //    exprès pour ne plus jamais être recouvert). ──────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/raft/raftguiempty.png");
    private static final Identifier TEX_LOGO = Identifier.of("harbor", "textures/gui/raft/raftlogo.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/raft/raftshadow.png");
    private static final Identifier TEX_BTN_GLOSS = Identifier.of("harbor", "textures/gui/raft/raftbutton1.png");
    private static final Identifier TEX_BTN_FLAT = Identifier.of("harbor", "textures/gui/raft/raftbutton.png");

    // dimensions réelles + intérieur MESURÉ (identiques à RaftScreen : même PNG)
    private static final int IMG_W = 2278, IMG_H = 1676;
    private static final float INT_L = 242, INT_R = 2036, INT_T = 303, INT_B = 1392;
    private static final int LOGO_W = 835, LOGO_H = 507;
    private static final int GLOSS_W = 717, GLOSS_H = 167, FLAT_W = 513, FLAT_H = 180;
    private static final int SHADOW_W = 1195, SHADOW_H = 648;

    /** échelle FIXE : largeur d'intérieur de référence proche de l'ancien
     *  dossier timbre (528 − 2×PAD = 480). */
    private static final float SCALE = 480f / (INT_R - INT_L);
    private static final int FRAME_W = Math.round(IMG_W * SCALE), FRAME_H = Math.round(IMG_H * SCALE);
    private static final int INT_X = Math.round(INT_L * SCALE), INT_Y = Math.round(INT_T * SCALE);
    private static final int INT_W = Math.round((INT_R - INT_L) * SCALE);
    private static final int INT_H = Math.round((INT_B - INT_T) * SCALE);

    // ── encres sur l'orange (mêmes tokens que RaftScreen : même asset) ────
    private static final int INK = 0xFF4A2E1B;          // texte principal, direct sur l'aplat
    private static final int INK_SOFT = 0xB34A2E1B;     // texte secondaire, direct sur l'aplat
    private static final int PLATE_CREAM = 0xFFFFEBD4;  // texte posé sur une plaque raftshadow
    private static final int PLATE_SOFT = 0xCCFFDDBC;   // secondaire sur plaque
    private static final int BTN_CREAM = 0xFFFDF6EC;    // libellé de bouton texturé
    private static final int BTN_DIM = 0x99EFDCC4;      // libellé désactivé
    private static final int TRACK = 0x3D4A2E1B;        // piste de jauge
    /** accent d'un palier encore VERROUILLÉ (ardoise éteinte, lisible sur l'orange). */
    private static final int LOCKED = 0xB3402A19;
    private static final int GUT = 12;

    private HullDataPayload data;
    private long openedAt;
    private boolean captured;

    private int[] upgradeZone;   // {x,y,w,h}
    private int pressedId = -1;
    private long pressedAt;

    // défilement de la liste des paliers (px), lissé
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public HullScreen(HullDataPayload data) {
        super(Text.translatable("harbor.ui.hull.title"));
        this.data = data;
    }

    public void update(HullDataPayload d) { this.data = d; }

    /** origine du CADRE (hors animation d'ouverture). */
    private int px() { return width / 2 - FRAME_W / 2; }
    private int py() {
        // réserve le débord du logo au-dessus du cadre (même principe que
        // MachineSkin.wordOverhang, mesuré sur la formule de RaftScreen).
        int logoW = Math.round(FRAME_W * 0.40f), logoH = Math.round(logoW * (LOGO_H / (float) LOGO_W));
        int over = Math.max(0, logoH - (INT_Y + Math.round(logoH * 0.34f)));
        return Math.max(over + 4, height / 2 - FRAME_H / 2);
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
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int fx = px(), fy = py() + (int) ((1 - open) * 26);

        MachineSkin.shadowPlate(ctx, fx - 6, fy - 2, FRAME_W + 12, FRAME_H + 14);
        ctx.drawTexture(TEX_PANEL, fx, fy, FRAME_W, FRAME_H, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);
        int ix = fx + INT_X, iy = fy + INT_Y;

        int pad = 10;
        int contentW = INT_W - 2 * pad;

        // solde CoinZ (pastille haut-droite)
        HarborLayout.badge(ctx, textRenderer, "⛃ " + Gold.format(data.balance()),
                ix + INT_W - pad, iy + 4, 17, HarborLayout.GOLD);

        HarborLayout.title(ctx, textRenderer, ix + pad, iy + 4,
                tr("harbor.ui.hull.headline"), contentW - 130, INK);

        int top = iy + 24;
        int colW = HarborLayout.colW(contentW, GUT, 2);
        int leftX = HarborLayout.colX(ix + pad, contentW, GUT, 2, 0);
        int rightX = HarborLayout.colX(ix + pad, contentW, GUT, 2, 1);

        // barre de progression du palier, en tête de la colonne gauche
        renderProgress(ctx, leftX, top + 2, colW);

        int listY = top + 16;
        int listBottom = iy + INT_H - 6;
        renderTiers(ctx, leftX, listY, listBottom, colW, mouseX, mouseY);
        renderUpgradePanel(ctx, rightX, listY, listBottom, colW, mouseX, mouseY, now);

        super.render(ctx, mouseX, mouseY, delta);

        // ── logo « RAFT » : EN DERNIER, par-dessus tout le contenu (règle projet /
        // même geste que RaftScreen — le cadre a été descendu exprès pour lui). ──
        int logoW = Math.round(FRAME_W * 0.40f), logoH = Math.round(logoW * (LOGO_H / (float) LOGO_W));
        int logoX = fx + FRAME_W / 2 - logoW / 2;
        int logoBottom = iy + Math.round(logoH * 0.34f);
        int logoY = logoBottom - logoH;
        ctx.drawTexture(TEX_LOGO, logoX, logoY, logoW, logoH, 0, 0, LOGO_W, LOGO_H, LOGO_W, LOGO_H);
    }

    // ══ barre de progression du palier actuel ═════════════════════════════
    private void renderProgress(DrawContext ctx, int x, int y, int w) {
        String lbl = tr("harbor.ui.hull.progress", data.level(), data.maxLevel());
        int lw = textRenderer.getWidth(t(lbl));
        int bw = Math.max(20, w - lw - HarborLayout.GAP);
        float frac = MathHelper.clamp((data.level() - 1) / (float) Math.max(1, data.maxLevel() - 1), 0f, 1f);
        HarborShaders.rrect(ctx, x, y, bw, 5, 2.5f, TRACK);
        HarborShaders.embossInset(ctx, x, y, bw, 5, 2.5f);
        if (frac > 0) HarborShaders.rrect(ctx, x, y, bw * frac, 5, 2.5f, HarborLayout.GOLD);
        HarborLayout.right(ctx, textRenderer, lbl, x + w, y - 3, HarborLayout.TEXT_H, INK_SOFT);
    }

    // ══ colonne PALIERS (défilable, sur plaque raftshadow) ═══════════════
    private void renderTiers(DrawContext ctx, int ox, int listY, int bottom, int ow,
                             int mouseX, int mouseY) {
        plate(ctx, ox - 4, listY - 4, ow + 8, bottom - listY + 8);

        int max = data.maxLevel();
        int rowH = 24, pitch = rowH + 4;
        viewH = bottom - listY;
        contentH = Math.max(0, max * pitch - 4);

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
            int accent = cur ? HarborLayout.GOLD : done ? HarborLayout.GREEN : LOCKED;

            // la ligne ACTUELLE est « sélectionnée », les paliers acquis prennent
            // le voile clair (pas de survol : la liste n'est pas cliquable)
            HarborLayout.rowBg(ctx, ox, cy, ow, rowH, cur, done);
            HarborShaders.rrect(ctx, ox + 6, cy + 5, 3, rowH - 10, 2, accent);

            int tx = ox + 14, rx = ox + ow - 8;
            // libellé palier + pastille « actuel » / ✓
            ctx.drawText(textRenderer, t(tr("harbor.ui.hull.tier", lvl)), tx, cy + 3,
                    (done || cur) ? PLATE_CREAM : PLATE_SOFT, false);
            if (cur) {
                HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.hull.current"),
                        rx, cy + 2, 13, PLATE_CREAM);
            } else if (done) {
                HarborLayout.right(ctx, textRenderer, "✓", rx, cy + 2,
                        HarborLayout.TEXT_H, HarborLayout.GREEN);
            }

            // 3 mini-stats sur une ligne (tronquées à la colonne)
            String stats = "📦 " + data.cargoCap()[i]
                    + "   📡 " + data.sonar()[i] + "   ⚙ " + data.cannon()[i];
            ctx.drawText(textRenderer, t(clip(stats, ow - 22)), tx, cy + rowH - 11,
                    (done || cur) ? PLATE_SOFT : 0x80FFDDBC, false);
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, ox + ow + 4, listY, viewH, contentH, viewH, off);
    }

    // ══ panneau AMÉLIORATION (palier suivant, sur plaque raftshadow) ══════
    private void renderUpgradePanel(DrawContext ctx, int ax, int ay, int bottom, int aw,
                                    int mouseX, int mouseY, long now) {
        upgradeZone = null;
        int ah = bottom - ay;
        plate(ctx, ax - 4, ay - 4, aw + 8, ah + 8);

        int cur = data.level(), max = data.maxLevel();
        ctx.drawText(textRenderer, t("§6" + tr("harbor.ui.hull.upgrade_hdr").toUpperCase()),
                ax + 10, ay + 4, HarborLayout.GOLD, false);

        if (cur >= max) {
            HarborLayout.label(ctx, textRenderer, t("⚓ " + tr("harbor.ui.hull.max")),
                    ax, ay + ah / 2 - 6, aw, 12, HarborLayout.GOLD);
            return;
        }

        int next = cur + 1, ni = next - 1, ci = cur - 1;
        int ix = ax + 10, iy = ay + 22, rowW = aw - 20;
        // deltas des 3 stats (courant → suivant)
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

        iy += 3;
        ctx.drawText(textRenderer, t(tr("harbor.ui.hull.cost")), ix, iy, PLATE_SOFT, false);
        HarborLayout.right(ctx, textRenderer, Gold.format(cost) + " ⛃", ix + rowW, iy - 1,
                HarborLayout.TEXT_H, okCoin ? HarborLayout.GOLD : RED);
        iy += 12;
        if (needTier > 0) {
            ctx.drawText(textRenderer, t("⚑ " + clip(tr(Reputation.tierKey(needTier)), rowW - 12)),
                    ix, iy, okRep ? HarborLayout.GREEN : RED, false);
            iy += 12;
        }

        // bouton AMÉLIORER : touche texturée raftbutton (même composant que RaftScreen)
        boolean can = okRep && okCoin;
        int bh = 22, bw = aw - 20, bx = ax + 10, by = ay + ah - 8 - bh;
        boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
        String label = !okRep ? tr("harbor.ui.hull.locked", tr(Reputation.tierKey(needTier)))
                : tr("harbor.ui.hull.next", next);
        drawTexButton(ctx, bx, by, bw, bh, label, can, hover, now);
        if (can) upgradeZone = new int[]{bx, by, bw, bh};
    }

    /** ligne « libellé : courant → suivant » (le suivant en vert s'il augmente). */
    private int deltaRow(DrawContext ctx, int x, int y, int rowW, String label, String from, String to) {
        String arrow = from + " → " + to;
        int aw = textRenderer.getWidth(t(arrow));
        ctx.drawText(textRenderer, t(clip(label, rowW - aw - 8)), x, y, PLATE_SOFT, false);
        boolean up = !from.equals(to);
        HarborLayout.right(ctx, textRenderer, arrow, x + rowW, y - 1, HarborLayout.TEXT_H,
                up ? HarborLayout.GREEN : PLATE_SOFT);
        return y + 13;
    }

    /** plaque {@code raftshadow.png} étirée : le socle des blocs de contenu
     *  (même composant que {@link RaftScreen#drawPlate}, dupliqué localement —
     *  méthode privée à l'instance d'origine). */
    private void plate(DrawContext ctx, int x, int y, int w, int h) {
        ctx.drawTexture(TEX_SHADOW, x, y, w, h, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
    }

    /** bouton PNG glossy/plat, comme {@link RaftScreen} : ratio natif, enfoncé
     *  ~130 ms après clic ou en permanence si désactivé. */
    private void drawTexButton(DrawContext ctx, int x, int y, int w, int h,
                               String label, boolean enabled, boolean hov, long now) {
        boolean pressed = !enabled || (pressedId == 0 && now - pressedAt < 130);
        int cy = y + h / 2;
        int dw = w, dh, dy;
        if (pressed) {
            dh = (int) (w * (FLAT_H / (float) FLAT_W));
            dy = cy - dh / 2 + 1;
            ctx.drawTexture(TEX_BTN_FLAT, x, dy, dw, dh, 0, 0, FLAT_W, FLAT_H, FLAT_W, FLAT_H);
            if (!enabled) HarborShaders.rrect(ctx, x + 1, dy + 1, dw - 2, dh - 2, dh / 2.6f, 0x66504438);
        } else {
            dh = (int) (w * (GLOSS_H / (float) GLOSS_W));
            dy = cy - dh / 2;
            ctx.drawTexture(TEX_BTN_GLOSS, x, dy, dw, dh, 0, 0, GLOSS_W, GLOSS_H, GLOSS_W, GLOSS_H);
            if (hov) HarborShaders.rrect(ctx, x + 2, dy + 2, dw - 4, dh - 4, dh / 2.6f, 0x2BFFFFFF);
        }
        Text txt = bold(t(label));
        float sc = Math.min(1f, (dw - 14) / (float) Math.max(1, textRenderer.getWidth(txt)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + dw / 2f, dy + dh / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, txt, -textRenderer.getWidth(txt) / 2, -textRenderer.fontHeight / 2,
                enabled ? BTN_CREAM : BTN_DIM, false);
        ctx.getMatrices().pop();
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
            pressedId = 0;
            pressedAt = Util.getMeasuringTimeMs();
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
