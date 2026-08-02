package gg.echelon.harbor.client;

import gg.echelon.harbor.network.VoteDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.net.URI;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /vote — DA DES ÉCRANS RÉCENTS (menu échap / CoinZ / machines).
 *
 * <p><b>Pourquoi ce skin.</b> Il n'existe AUCUN asset de vote dans
 * {@code assets/harbor/textures/gui/} ni dans le dépôt de la direction
 * ({@code HarborAsset/}) — pas de {@code voteUi/}, pas de panneau générique
 * réutilisable. Plutôt que d'inventer une texture ou de retomber sur le dossier
 * « timbre » vectoriel {@code HarborUi.folder()}, on décline le <b>cadre
 * 9-tranches des machines</b> ({@link MachineSkin}), fait exactement pour ça :
 * {@code machine_back.png} blité en structure, plaques d'ombre
 * {@code machine_shadow.png}, et le <b>mot-symbole à cheval sur le bord haut</b>
 * blité EN DERNIER. Les boutons « VOTER » sont les boutons TEXTURÉS de la
 * direction ({@code loto/button.png} sur socle {@code harbor/shadow.png}, encre
 * foncée, enfoncement d'1 px au survol) — le même composant que la pile du menu
 * échap.</p>
 *
 * <p><b>Rien de la logique ne change.</b> Tout vient toujours du serveur
 * ({@link VoteDataPayload}) : sites (nom, URL, récompense), état
 * « disponible / encore 2 h 14 », série, jauge de voteparty et paliers de votes
 * cumulés. <b>Aucune décision côté client.</b></p>
 *
 * <p>Rendu : textures/formes → {@code ctx.draw()} → texte ; mot-symbole en
 * dernier. Tous les {@link Text} sont préparés hors rendu — zéro allocation par
 * frame dans le cas courant. Les zones cliquables ({@link #zones}) sont
 * remplies PENDANT le dessin : dessin et {@link #mouseClicked} partagent donc
 * la même et unique source de coordonnées.</p>
 */
public class VoteScreen extends Screen {

    // ── assets de la direction (aucun n'est propre au vote : ils sont partagés) ──
    private static final Identifier TEX_BTN = Identifier.of("harbor", "textures/gui/loto/button.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    private static final int BTN_W = 513, BTN_H = 180;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** encre foncée du bouton de la DA (identique au menu échap). */
    private static final int BTN_INK = 0xFF17130E;
    private static final int BTN_INK_OFF = 0x8817130E;

    private static final int W = 380;
    private static final int ROW_GAP = 8;
    private static final int BAND_H = 22;
    private static final int BTN_W_PX = 84, BTN_H_PX = 20;

    // décalages verticaux depuis bodyY — SOURCE UNIQUE de la géométrie :
    // ils servent à la fois au calcul de la hauteur du cadre et au dessin.
    private static final int DESC_DY = HarborLayout.TITLE_BLOCK - HarborLayout.GAP;
    private static final int INFO_DY = DESC_DY + HarborLayout.TEXT_H + HarborLayout.GAP;
    private static final int GOAL_DY = INFO_DY + BAND_H + 4;
    private static final int ROWS_DY = GOAL_DY + BAND_H + HarborLayout.GAP + 6;
    /** bouton « J'ai voté » : large, centré, sous la liste des sites. */
    private static final int CHECK_W_PX = 150;
    /** marge basse : le bouton « J'ai voté » + son air. */
    private static final int FOOT = HarborLayout.GAP + BTN_H_PX + 16;

    private VoteDataPayload data;

    // ── libellés préparés (aucune concaténation ni allocation par frame) ──
    private Text[] names = new Text[0], rewards = new Text[0], states = new Text[0];
    private Text[] namesFit = new Text[0], rewardsFit = new Text[0];
    private int[] fitW = new int[0];
    private boolean[] ready = new boolean[0];
    private Text headBadge, streakLine, partyLine, goalLine, goalReward;
    private Text lblDesc;
    /** onglet et titre : gardés en {@link String} (API de folder/title) et le
     *  tableau d'onglets est alloué UNE fois — jamais par frame. */
    private String sHeadline;
    private String[] tabs;
    private long lastSecond = -1;

    private long openedAt;
    private boolean captured;
    private int hovered = -1;
    private int rowH;

    /** {x, y, w, h} du bouton de chaque site, NON enfoncé. Rempli au dessin. */
    private int[][] zones = new int[0][];

    // ── bouton « J'ai voté » (second canal, à la demande) ────────────────
    /** libellé préparé une fois : « J'AI VOTÉ », ou « VÉRIF. INDISPO » si le
     *  SERVEUR dit qu'aucun site n'est vérifiable. */
    private Text lblCheck;
    /** alloué UNE fois puis muté au dessin : zéro allocation par frame. */
    private final int[] checkZone = new int[]{0, 0, 0, 0};
    private boolean checkHover;
    /** cadence anti-clic-fou CÔTÉ CLIENT — confort d'affichage UNIQUEMENT.
     *  La vraie limite est serveur ({@code VoteCheck.COOLDOWN_MS}) : un client
     *  modifié qui ignore celle-ci se fait simplement répondre « attends ». */
    private long checkSentAt = -100_000L;
    private static final long CHECK_UI_LOCK_MS = 3_000L;

    public VoteScreen(VoteDataPayload payload) {
        super(Text.translatable("harbor.ui.vote.title"));
        this.data = payload;
        rebuild();
    }

    /** rafraîchissement à chaud (le serveur repousse l'état après un vote). */
    public void update(VoteDataPayload payload) {
        this.data = payload;
        lastSecond = -1;
        rebuild();
    }

    // ── préparation des libellés ────────────────────────────────────────

    private void rebuild() {
        List<VoteDataPayload.Site> sites = data.sites();
        int n = sites.size();
        if (names.length != n) {
            names = new Text[n];
            rewards = new Text[n];
            states = new Text[n];
            namesFit = new Text[n];
            rewardsFit = new Text[n];
            fitW = new int[n];
            ready = new boolean[n];
            zones = new int[n][];
        }
        for (int i = 0; i < n; i++) {
            VoteDataPayload.Site s = sites.get(i);
            names[i] = HarborUi.bold(t("🌐 " + s.name()));
            rewards[i] = t(s.reward());
            ready[i] = s.readyMs() <= 0;
            states[i] = HarborUi.bold(t(ready[i] ? tr("harbor.ui.vote.button") : waitLabel(s.readyMs())));
            fitW[i] = -1;
            // alloué UNE fois puis muté au dessin : zéro allocation par frame
            if (zones[i] == null) zones[i] = new int[]{0, 0, 0, 0};
        }
        headBadge = t(tr("harbor.ui.vote.count", data.votes()));
        streakLine = t(tr("harbor.ui.vote.streak", data.streak(), data.best()));
        partyLine = t(tr("harbor.ui.vote.party", data.partyVotes(), data.partyTarget()));
        if (data.goalAt() <= 0) {          // tous les paliers débloqués
            goalLine = t(tr("harbor.ui.vote.goal.done", data.goalsTotal()));
            goalReward = null;
        } else {
            goalLine = t(tr("harbor.ui.vote.goal", data.goalsDone(), data.goalsTotal(),
                    data.votes(), data.goalAt()));
            String gr = data.goalReward();
            goalReward = gr == null || gr.isEmpty() ? null : t(gr);
        }
        // Le SERVEUR dit si la vérification à la demande est armée. Non armée,
        // le bouton reste visible mais grisé et le dit : le joueur comprend
        // qu'il n'y a rien à cliquer, plutôt que de cliquer dans le vide.
        lblCheck = HarborUi.bold(t(tr(data.canCheck()
                ? "harbor.ui.vote.check" : "harbor.ui.vote.check.off")));
        rowH = HarborLayout.ROW_H + 4;
    }

    /** libellés constants : construits UNE fois. */
    private void buildLabels() {
        if (tabs != null) return;
        tabs = new String[]{tr("harbor.ui.vote.tab")};
        sHeadline = tr("harbor.ui.vote.headline");
        lblDesc = t(tr("harbor.ui.vote.desc"));
    }

    /**
     * Temps restant LISIBLE : « 1 j 03 h », « 21 h 51 », « 47 min », « 30 s ».
     *
     * <p>Le jour est sorti explicitement : un site à 24 h de délai affichait
     * « 23 h 12 » puis, la minute suivante, « 1439 min » sur les anciennes
     * versions — un joueur ne fait pas cette division de tête. Les minutes sont
     * sur deux chiffres pour que le libellé ne change pas de largeur à chaque
     * tour d'horloge (« 2 h 9 » → « 2 h 09 »).</p>
     */
    private static String fmtLeft(long ms) {
        long s = Math.max(0L, ms) / 1000L;
        if (s >= 86_400L)
            return (s / 86_400L) + " j " + String.format("%02d", (s % 86_400L) / 3600L) + " h";
        if (s >= 3600L) return (s / 3600L) + " h " + String.format("%02d", (s % 3600L) / 60L);
        if (s >= 60L) return (s / 60L) + " min";
        return s + " s";
    }

    /** « dans 21 h 51 » — le nu « 21 h 51 » ne disait pas de quoi il parlait. */
    private static String waitLabel(long ms) { return tr("harbor.ui.vote.wait", fmtLeft(ms)); }

    @Override
    protected void init() {
        buildLabels();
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

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        buildLabels();
        long now = Util.getMeasuringTimeMs();

        // décompte : on ne refabrique les libellés qu'une fois par seconde
        long sec = now / 1000L;
        if (sec != lastSecond) { lastSecond = sec; refreshStates(); }

        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);

        int n = names.length;
        int rowsH = n == 0 ? 0 : n * (rowH + ROW_GAP) - ROW_GAP;
        int h = MachineSkin.TAB_H + ROWS_DY + rowsH + FOOT;

        int x = width / 2 - W / 2;
        // le cadre descend du demi-débord réservé au mot-symbole (cf. ResearchScreen)
        int over = MachineSkin.wordOverhang(W);
        int y = Math.max(over + 2, height / 2 - h / 2 + over / 2) + (int) ((1 - open) * 26);

        // ── PASSE 1 : cadre métal 9-tranches + plaques + jauges + boutons ──
        MachineSkin.folder(ctx, textRenderer, x, y, W, h, tabs, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        final int pad = HarborLayout.PAD;
        final int innerX = x + pad, innerW = W - pad * 2;
        final int infoY = bodyY + INFO_DY, goalY = bodyY + GOAL_DY, rowsTop = bodyY + ROWS_DY;

        // bandeau série + voteparty : logement creusé + jauge (calculée serveur)
        MachineSkin.well(ctx, innerX, infoY, innerW, BAND_H, 5f);
        int target = Math.max(1, data.partyTarget());
        int fill = (int) (innerW * MathHelper.clamp(data.partyVotes() / (float) target, 0f, 1f));
        if (fill > 2) HarborShaders.rrect(ctx, innerX, infoY, fill, BAND_H, 5f, 0x662AA88C);

        // bandeau paliers cumulés : progression ENTRE le palier précédent et le prochain
        MachineSkin.well(ctx, innerX, goalY, innerW, BAND_H, 5f);
        int span = Math.max(1, data.goalAt() - data.goalFrom());
        float gp = data.goalAt() <= 0 ? 1f
                : MathHelper.clamp((data.votes() - data.goalFrom()) / (float) span, 0f, 1f);
        int gfill = (int) (innerW * gp);
        if (gfill > 2) HarborShaders.rrect(ctx, innerX, goalY, gfill, BAND_H, 5f, 0x66C8A03C);

        // lignes des sites : plaque d'ombre + plaque métal + bouton texturé
        hovered = -1;
        for (int i = 0; i < n; i++) {
            float ease = MathHelper.clamp((now - openedAt - 45L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = innerX - (int) ((1 - ease) * 26);
            int ry = rowsTop + i * (rowH + ROW_GAP);

            MachineSkin.shadowPlate(ctx, rx, ry, innerW, rowH);
            MachineSkin.plate(ctx, rx + 2, ry + 2, innerW - 4, rowH - 4, 5f);

            int bx = rx + innerW - BTN_W_PX - HarborLayout.GAP;
            int by = ry + (rowH - BTN_H_PX) / 2;
            int[] z = zones[i];
            z[0] = bx; z[1] = by; z[2] = BTN_W_PX; z[3] = BTN_H_PX;
            boolean hov = ready[i] && HarborLayout.hit(mouseX, mouseY, bx, by, BTN_W_PX, BTN_H_PX);
            if (hov) hovered = i;
            drawDaButtonPlate(ctx, bx, by, BTN_W_PX, BTN_H_PX, hov, ready[i]);
        }

        // ── bouton « J'ai voté » : le SECOND canal, centré sous la liste ──
        int cx = x + (W - CHECK_W_PX) / 2;
        int cy = rowsTop + rowsH + HarborLayout.GAP + 2;
        checkZone[0] = cx; checkZone[1] = cy; checkZone[2] = CHECK_W_PX; checkZone[3] = BTN_H_PX;
        boolean checkOn = data.canCheck() && now - checkSentAt > CHECK_UI_LOCK_MS;
        checkHover = checkOn && HarborLayout.hit(mouseX, mouseY, cx, cy, CHECK_W_PX, BTN_H_PX);
        drawDaButtonPlate(ctx, cx, cy, CHECK_W_PX, BTN_H_PX, checkHover, checkOn);

        ctx.draw();   // scellement obligatoire : la passe 1 est texturée

        // ── PASSE 2 : textes ──────────────────────────────────────────────
        int badgeW = HarborLayout.badge(ctx, textRenderer, headBadge,
                x + W - pad, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, innerX, HarborLayout.titleY(bodyY),
                sHeadline, innerW - badgeW - HarborLayout.GAP, MachineSkin.CREAM);
        ctx.drawText(textRenderer, lblDesc, innerX, bodyY + DESC_DY, MachineSkin.CREAM_FAINT, false);

        ctx.drawText(textRenderer, streakLine, innerX + 10, infoY + 7, HarborLayout.GOLD, false);
        HarborLayout.right(ctx, textRenderer, partyLine, innerX + innerW - 10, infoY, BAND_H,
                HarborLayout.GREEN);

        ctx.drawText(textRenderer, goalLine, innerX + 10, goalY + 7, HarborLayout.GOLD, false);
        if (goalReward != null)
            HarborLayout.right(ctx, textRenderer, goalReward, innerX + innerW - 10, goalY, BAND_H,
                    MachineSkin.CREAM_DIM);

        for (int i = 0; i < n; i++) {
            int[] z = zones[i];
            if (z == null) continue;
            int rx = z[0] + BTN_W_PX + HarborLayout.GAP - innerW;   // même origine que la passe 1
            int ry = rowsTop + i * (rowH + ROW_GAP);
            int nameW = z[0] - HarborLayout.GAP - (rx + 12);
            if (fitW[i] != nameW) {
                fitW[i] = nameW;
                namesFit[i] = clipText(names[i], nameW);
                rewardsFit[i] = clipText(rewards[i], nameW);
            }
            ctx.drawText(textRenderer, namesFit[i], rx + 12, ry + 9, MachineSkin.CREAM, false);
            ctx.drawText(textRenderer, rewardsFit[i], rx + 12, ry + 21, MachineSkin.CREAM_FAINT, false);
            drawDaButtonLabel(ctx, states[i], z[0], z[1], BTN_W_PX, BTN_H_PX, hovered == i, ready[i]);
        }
        drawDaButtonLabel(ctx, lblCheck, checkZone[0], checkZone[1], CHECK_W_PX, BTN_H_PX,
                checkHover, checkOn);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    /**
     * socle + plaque du bouton de la DA ({@code loto/button.png}) — passe 1.
     * Enfoncement d'1 px au survol, voile clair au survol, voile sombre quand le
     * site n'est pas encore votable.
     */
    private void drawDaButtonPlate(DrawContext ctx, int bx, int by, int bw, int bh,
                                   boolean hov, boolean enabled) {
        int yy = by + (hov ? 1 : 0);
        int padX = Math.max(3, bw / 20);
        ctx.drawTexture(TEX_SHADOW, bx - padX, yy - 2, bw + padX * 2, bh + 6,
                0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        ctx.drawTexture(TEX_BTN, bx, yy, bw, bh, 0, 0, BTN_W, BTN_H, BTN_W, BTN_H);
        if (!enabled) HarborShaders.rrect(ctx, bx, yy, bw, bh, bh / 3f, 0x55000000);
        else if (hov) HarborShaders.rrect(ctx, bx + 2, yy + 2, bw - 4, bh - 4, bh / 3f, 0x2EFFFFFF);
    }

    /** libellé centré du bouton, encre foncée sur la plaque claire — passe 2. */
    private void drawDaButtonLabel(DrawContext ctx, Text label, int bx, int by, int bw, int bh,
                                   boolean hov, boolean enabled) {
        int yy = by + (hov ? 1 : 0);
        int tw = textRenderer.getWidth(label);
        float sc = Math.min(1f, (bw - 10) / (float) Math.max(1, tw));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(bx + bw / 2f, yy + bh / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -tw / 2, -textRenderer.fontHeight / 2,
                enabled ? BTN_INK : BTN_INK_OFF, false);
        ctx.getMatrices().pop();
    }

    /** re-formate uniquement les décomptes (1×/s). */
    private void refreshStates() {
        List<VoteDataPayload.Site> sites = data.sites();
        for (int i = 0; i < states.length && i < sites.size(); i++) {
            long left = sites.get(i).readyMs();
            boolean now = left <= 0;
            if (now && ready[i]) continue;      // déjà « VOTER » : rien à réallouer
            ready[i] = now;
            states[i] = HarborUi.bold(t(now ? tr("harbor.ui.vote.button") : waitLabel(left)));
        }
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // ── « J'ai voté » : on ENVOIE, on ne conclut rien ──
        // Le paquet ne transporte AUCUNE donnée : le serveur sait qui a cliqué,
        // choisit seul les sites à interroger, applique seul la limite de
        // fréquence et verse seul la récompense. Le retour arrive par le fil
        // d'infos ({@code Notify}) puis par un rafraîchissement de cet écran.
        if (HarborLayout.hit(mx, my, checkZone[0], checkZone[1], checkZone[2], checkZone[3])) {
            long now = Util.getMeasuringTimeMs();
            if (data.canCheck() && now - checkSentAt > CHECK_UI_LOCK_MS) {
                checkSentAt = now;
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 0.9f);
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        new gg.echelon.harbor.network.VoteCheckPayload());
            }
            return true;
        }

        // MÊME source de coordonnées que le dessin : le tableau zones[].
        for (int i = 0; i < zones.length; i++) {
            int[] z = zones[i];
            if (z == null || !ready[i] || !HarborLayout.hit(mx, my, z[0], z[1], z[2], z[3])) continue;
            if (i >= data.sites().size()) return true;
            String url = data.sites().get(i).url();
            if (url != null && !url.isBlank()) {
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
                try {
                    Util.getOperatingSystem().open(URI.create(url));
                } catch (Exception ignored) {
                    // URL mal formée dans la config : on ne casse pas l'écran
                }
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** tronque un libellé à {@code maxW} px avec « … ». Ne réalloue QUE s'il
     *  déborde réellement (le cas courant ne coûte rien). */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        StringBuilder sb = new StringBuilder(src.getString());
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
