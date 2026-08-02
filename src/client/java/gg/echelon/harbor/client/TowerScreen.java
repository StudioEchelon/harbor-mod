package gg.echelon.harbor.client;

import gg.echelon.harbor.network.TowerActionPayload;
import gg.echelon.harbor.network.TowerDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.CREAM;
import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /tour — LA TOUR DE COMBAT : présentation du mode, record perso, top 5 des
 * grimpeurs, et LE bouton d'entrée. C'est la SEULE porte de la Tour depuis la
 * dépose de l'entrée par bloc.
 *
 * <p>Cadre : {@link MachineSkin#folder} (9-tranches {@code machine_back.png},
 * plus de dossier « timbre » vectoriel). Le CONTENU (cartes, badge, boutons)
 * reste 100 % {@link HarborUi} / {@link HarborShaders} / {@link HarborLayout}
 * — seul le matériau du cadre englobant a changé.
 *
 * <p>Réseau : le serveur pousse un {@link TowerDataPayload} sur {@code /tour}
 * (l'écran s'ouvre à la réception, cf. {@code HarborClient}) ; le bouton répond
 * par un {@link TowerActionPayload} — toutes les gardes restent côté serveur.</p>
 */
public class TowerScreen extends Screen {

    private static final int W = 432, H = 282;

    // ── état ──────────────────────────────────────────────────────────────
    private final TowerDataPayload data;
    private long openedAt;
    private boolean captured;
    private boolean btnHover;
    private int btnX, btnY, btnW, btnH;

    // ── caches construits UNE fois (zéro allocation par frame) ────────────
    private Text descText, rulesHeader, topHeader, topEmpty, gainsText, noteText;
    private final Text[] ruleGlyph = new Text[5];
    private final Text[] ruleText = new Text[5];
    private Text[] topMedal, topName, topFloor;
    private String badgeLabel, titleLabel, btnLabel;
    private boolean btnEnabled;
    private int btnAccent;

    public TowerScreen(TowerDataPayload data) {
        super(Text.translatable("harbor.ui.tower.title"));
        this.data = data;
        buildCaches();
    }

    private void buildCaches() {
        titleLabel = tr("harbor.ui.tower.headline");
        badgeLabel = tr("harbor.ui.tower.best", data.myBest());
        descText = t(tr("harbor.ui.tower.desc"));
        rulesHeader = null; // dessiné via sectionHeader (String)
        topHeader = null;
        topEmpty = t(tr("harbor.ui.tower.top_empty"));
        gainsText = t(tr("harbor.ui.tower.gains"));

        String[] glyphs = {"⚔", "🗼", "⛃", "☠", "⚑"};
        String[] keys = {"rule1", "rule2", "rule3", "rule4", "rule5"};
        for (int i = 0; i < 5; i++) {
            ruleGlyph[i] = t(glyphs[i]);
            ruleText[i] = t(tr("harbor.ui.tower." + keys[i]));
        }

        int n = data.topNames().size();
        topMedal = new Text[n];
        topName = new Text[n];
        topFloor = new Text[n];
        for (int i = 0; i < n; i++) {
            topMedal[i] = t(i == 0 ? "①" : i == 1 ? "②" : i == 2 ? "③" : (i + 1) + ".");
            topFloor[i] = t(tr("harbor.ui.tower.floor_n", data.topFloors().get(i)));
        }

        // bouton : l'action OU la raison du refus — décidé une fois, à l'ouverture
        switch (data.blocked()) {
            case 1 -> {           // run en cours : le bouton devient « ENCAISSER »
                btnLabel = tr("harbor.ui.tower.cashout");
                btnEnabled = true;
                btnAccent = HarborLayout.GOLD;
                noteText = t(tr("harbor.ui.tower.busy", data.floor(),
                        gg.echelon.harbor.game.Gold.format(data.gold())));
            }
            case 2 -> {
                btnLabel = tr("harbor.ui.tower.enter");
                btnEnabled = false;
                btnAccent = HarborLayout.GREEN;
                noteText = t(tr("harbor.ui.tower.in_dungeon"));
            }
            case 3 -> {
                btnLabel = tr("harbor.ui.tower.enter");
                btnEnabled = false;
                btnAccent = HarborLayout.GREEN;
                noteText = t(tr("harbor.ui.tower.full"));
            }
            default -> {
                btnLabel = tr("harbor.ui.tower.enter");
                btnEnabled = true;
                btnAccent = HarborLayout.GREEN;
                noteText = null;
            }
        }
    }

    // ══ cycle de vie ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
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

    // ══ rendu ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.tower.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        final int pad = HarborLayout.PAD;

        // ── en-tête : titre + pastille record (or) ────────────────────────
        int badgeW = HarborLayout.badge(ctx, textRenderer, badgeLabel,
                x + W - pad, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                titleLabel, W - pad * 2 - badgeW - HarborLayout.GAP, CREAM);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        ctx.drawText(textRenderer, descText, x + pad, descY, HarborLayout.PALE, false);

        // ── deux colonnes : règles | top grimpeurs ────────────────────────
        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;
        int colW = HarborLayout.colW(W - pad * 2, HarborLayout.GAP, 2);
        int cardH = 118;
        int lx = HarborLayout.colX(x + pad, W - pad * 2, HarborLayout.GAP, 2, 0);
        int rx = HarborLayout.colX(x + pad, W - pad * 2, HarborLayout.GAP, 2, 1);

        // cartes feutrées (PASSE FORMES d'abord, textes ensuite)
        card(ctx, lx, top, colW, cardH);
        card(ctx, rx, top, colW, cardH);

        // colonne GAUCHE — les règles
        HarborLayout.sectionHeader(ctx, textRenderer, lx + 10, top + 8,
                tr("harbor.ui.tower.rules"));
        int ry = top + 8 + HarborLayout.TEXT_H + 6;
        int step = (cardH - (8 + HarborLayout.TEXT_H + 6) - 6) / 5;
        for (int i = 0; i < 5; i++) {
            int yy = ry + i * step;
            ctx.drawText(textRenderer, ruleGlyph[i], lx + 10, yy, HarborLayout.GOLD, false);
            ctx.drawText(textRenderer, ruleText[i], lx + 24, yy, CREAM, false);
        }

        // colonne DROITE — top 5 des grimpeurs
        HarborLayout.sectionHeader(ctx, textRenderer, rx + 10, top + 8,
                tr("harbor.ui.tower.top"));
        if (topName.length == 0) {
            HarborLayout.label(ctx, textRenderer, topEmpty, rx, top + 20, colW,
                    cardH - 26, HarborLayout.SUBTLE);
        } else {
            for (int i = 0; i < topName.length; i++) {
                int yy = ry + i * step;
                ctx.drawText(textRenderer, topMedal[i], rx + 10, yy,
                        i < 3 ? HarborLayout.GOLD : HarborLayout.SUBTLE, false);
                if (topName[i] == null) {   // tronqué UNE fois, à la 1re frame
                    int nw = colW - 10 - 16 - 6
                            - textRenderer.getWidth(topFloor[i]) - 6 - 10;
                    topName[i] = t(clip(data.topNames().get(i), nw));
                }
                ctx.drawText(textRenderer, topName[i], rx + 26, yy, CREAM, false);
                HarborLayout.right(ctx, textRenderer, topFloor[i], rx + colW - 10,
                        yy, HarborLayout.TEXT_H, HarborLayout.GOLD);
            }
        }

        // ── barème + bouton ───────────────────────────────────────────────
        int gy = top + cardH + HarborLayout.GAP;
        HarborLayout.label(ctx, textRenderer, gainsText, x + pad, gy, W - pad * 2,
                HarborLayout.TEXT_H + 2, HarborLayout.SUBTLE);

        btnW = W - pad * 2;
        btnH = HarborLayout.BTN_H + 2;
        btnX = x + pad;
        btnY = y + H - btnH - 14;
        btnHover = btnEnabled && HarborLayout.hit(mouseX, mouseY, btnX, btnY, btnW, btnH);
        HarborLayout.button(ctx, textRenderer, btnX, btnY, btnW, btnH,
                btnLabel, btnHover, btnEnabled, btnAccent);
        if (noteText != null) {
            HarborLayout.label(ctx, textRenderer, noteText, x + pad,
                    btnY - HarborLayout.TEXT_H - 4, btnW, HarborLayout.TEXT_H + 2,
                    btnEnabled ? HarborLayout.GOLD : 0xFFFFB0A8);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    /** carte interne feutrée (fond + relief), le langage de forme du kit. */
    private static void card(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.shadow(ctx, x + 1, y + 2, w, h, HarborLayout.RADIUS, 6f, 0x4A17242A);
        HarborShaders.rrect(ctx, x, y, w, h, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossTop(ctx, x, y, w, h, HarborLayout.RADIUS);
    }

    // ══ entrées ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (btnEnabled && HarborLayout.hit(mx, my, btnX, btnY, btnW, btnH)) {
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
            // 0 = entrer · 1 = encaisser (le bouton devient « ENCAISSER » en run)
            ClientPlayNetworking.send(new TowerActionPayload(
                    (byte) (data.blocked() == 1 ? 1 : 0)));
            if (client != null) client.setScreen(null);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
