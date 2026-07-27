package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Lab;
import gg.echelon.harbor.network.LabActionPayload;
import gg.echelon.harbor.network.LabDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * LABORATOIRE DE RECHERCHE (/labo, clic droit sur le bloc) — améliorations à
 * niveaux façon Clash of Clans, sur le panneau PAYSAGE {@code labo.png}.
 * Exception DA assumée, pattern {@link KitsScreen} : panneau + plaques
 * {@code shadow.png} en drawTexture, textes et surbrillances au kit
 * HarborUi/HarborShaders. Le wordmark graffiti (bande haute du PNG) est
 * re-blitté EN DERNIER : il ne peut jamais être recouvert.
 *
 * <p>10 cartes d'amélioration en 2 colonnes DÉFILANTES (clipping strict
 * {@code enableScissor}, pattern {@link KitsScreen}) + panneau d'état FIXE en
 * colonne de droite, toujours visible (recherche en cours, barre de progression
 * temps réel, « Terminer maintenant » premium). Zéro allocation par frame :
 * tout texte variable est caché et reconstruit à la SECONDE (clé = secondes
 * restantes), jamais à la frame.</p>
 */
public class LaboScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/labo/labo.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives (mesurées au pixel, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 2058;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** intérieur vert moyen (RGB 89,176,131) de labo.png, en pixels SOURCE :
     *  X 356..3228, Y 533..1953. Cadre navy : haut à y=362. */
    private static final float CARD_L = 356, CARD_R = 3228, CARD_B = 1953;
    /** le wordmark graffiti + son reflet fantôme plongent jusqu'à y≈792 au
     *  centre (mesuré, seuil 35) → tout le contenu démarre SOUS cette ligne. */
    private static final float CONTENT_T = 810;

    // ── monnaies (symbole de coût NON câblé en dur : une seule constante,
    //    à basculer avec la façade Lab.labSpend → Gold) ──
    private static final String COST_SYMBOL = gg.echelon.harbor.game.Gold.SYMBOL;   // Or : coût des recherches
    /** premium (« Terminer maintenant ») : CoinZ, assumé distinct. */
    private static final String PREMIUM_SYMBOL = gg.echelon.harbor.game.CoinZ.SYMBOL;  // CoinZ : « Terminer maintenant »

    // ── encres (palette de KitsScreen : navy sur menthe, crème sur plaque) ─
    private static final int INK_NAVY = 0xFF13314B;
    private static final int INK_SOFT = 0xB313314B;
    private static final int PLATE_CREAM = 0xFFF4F9FC;
    private static final int PLATE_SOFT = 0xCCC7DAE6;
    private static final int PIP_ON = 0xFF6BE8A2;
    private static final int PIP_OFF = 0x5513314B;
    private static final int GOLD = 0xFFFFD060;
    private static final int WAITING = 0xFFF2B33D;
    private static final int BAR_TRACK = 0x3300121E;
    private static final int BAR_FILL = 0xCC6BE8A2;

    // ── état serveur ──────────────────────────────────────────────────────
    private LabDataPayload data;
    /** instant absolu de fin, dérivé UNE fois de remainingMs à la réception. */
    private long endAt;
    /** durée totale de la recherche en cours (pour la barre), ms. */
    private long totalMs;

    // ── caches (zéro allocation par frame) ────────────────────────────────
    private final Text[] name = new Text[Lab.TRACKS];
    private final Text[] desc = new Text[Lab.TRACKS];
    private final Text[] pips = new Text[Lab.TRACKS];
    private final Text[] effect = new Text[Lab.TRACKS];
    private final Text[] price = new Text[Lab.TRACKS];
    private final ItemStack[] icon = new ItemStack[Lab.TRACKS];
    private Text headline, hint, balanceText, researchLabel, maxLabel, busyLabel,
            noneLabel, pickLabel, progressTitle, activeName;
    /** libellé « GRATUIT (jeton) » des boutons quand ≥ 1 jeton est crédité. */
    private String freeStr;
    private Text remainText, finishText;
    /** clé du cache temps restant : secondes. Change 1×/s, pas 1×/frame. */
    private long remainKey = Long.MIN_VALUE;
    /** anti-spam du refresh « recherche finie » : au plus 1 envoi par seconde. */
    private long lastRefreshSent;
    /** versions tronquées « … » + largeur de calcul (pattern KitsScreen) :
     *  recalculées seulement si la mise en page change, jamais par frame. */
    private final Text[] nameFit = new Text[Lab.TRACKS];
    private final Text[] descFit = new Text[Lab.TRACKS];
    private final Text[] effectFit = new Text[Lab.TRACKS];
    private final int[] nameFitW = new int[Lab.TRACKS];
    private final int[] descFitW = new int[Lab.TRACKS];
    private final int[] effectFitW = new int[Lab.TRACKS];

    // ── animation / zones ─────────────────────────────────────────────────
    private long openedAt;
    private boolean opened;
    /** zones cliquables {x, y, x2, y2, track} ; finishZone à part. */
    private final List<int[]> researchZones = new ArrayList<>();
    private int[] finishZone;
    /** défilement des cartes (px) + bornes, pattern KitsScreen. */
    private float scroll, maxScroll;
    /** viewport des cartes {x, y, x2, y2} + pas de molette — posés au rendu. */
    private int svX, svY, svX2, svY2, svStep;

    // ══ ARMEMENT (upgrades harpon façon Kingdom Rush) ═════════════════════
    private enum Mode { RESEARCH, ARM }
    private Mode mode = Mode.RESEARCH;
    /** zones du mode ARMEMENT : {x, y, x2, y2, code} — code 0..3 = achat de
     *  rang, 10..13 = tuile de spécialisation, -1 = cliquable mais refusé. */
    private final List<int[]> armZones = new ArrayList<>();
    private int[] togZoneResearch, togZoneArm;
    private Text togResearch, togArm;
    private Text armHandTitle, armGunTitle, specHeader, lockedText, confirmText, chosenText;
    private ItemStack handIcon, gunIcon;
    private final Text[] armName = new Text[Lab.ARM_TRACKS];
    private final Text[] armStarsOn = new Text[Lab.ARM_TRACKS];
    private final Text[] armStarsOff = new Text[Lab.ARM_TRACKS];
    private final Text[] armEffect = new Text[Lab.ARM_TRACKS];
    /** libellé du bouton d'achat = le COÛT du prochain rang (null au max). */
    private final String[] armPriceStr = new String[Lab.ARM_TRACKS];
    private String rankMaxStr;
    private final Text[] specName = new Text[4];
    private final Text[] specNameStruck = new Text[4];
    private final Text[] specDesc = new Text[4];
    private Text specCostHand, specCostGun;
    /** confirmation en deux clics du choix de spé : tuile armée + horodatage
     *  (le 2e clic dans les 4 s valide, sinon la demande expire). */
    private int pendingSpec = -1;
    private long pendingSpecAt;

    public LaboScreen(LabDataPayload data) {
        super(Text.translatable("harbor.ui.labo.title"));
        apply(data);
    }

    /** rafraîchi par le serveur après chaque action / fin de recherche. */
    public void update(LabDataPayload d) {
        apply(d);
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** reconstruit TOUS les caches — appelé uniquement à la réception d'un
     *  payload, jamais pendant le rendu. */
    private void apply(LabDataPayload d) {
        this.data = d;
        long now = Util.getMeasuringTimeMs();
        endAt = now + Math.max(0, d.remainingMs());
        remainKey = Long.MIN_VALUE;
        remainText = null;
        finishText = null;
        if (d.activeTrack() >= 0) {
            int lv = MathHelper.clamp(d.levels()[d.activeTrack()], 0, Lab.MAX_LEVEL - 1);
            totalMs = Lab.DURATIONS_MIN[lv] * 60_000L;
            activeName = HarborUi.bold(t(tr("harbor.ui.labo.track" + d.activeTrack()).toUpperCase()));
        } else {
            totalMs = 0;
            activeName = null;
        }
        if (icon[0] == null) {
            icon[Lab.T_DRIFT] = new ItemStack(Items.BARREL);
            icon[Lab.T_BORDER] = new ItemStack(Items.MAP);
            icon[Lab.T_LOOT] = new ItemStack(Items.GOLD_INGOT);
            icon[Lab.T_HARPOON] = new ItemStack(gg.echelon.harbor.HarborBlocks.HARPOON);
            icon[Lab.T_DOUBLE] = new ItemStack(Items.EMERALD);
            icon[Lab.T_LEARN] = new ItemStack(Items.ENCHANTED_BOOK);
            icon[Lab.T_CANTEEN] = new ItemStack(gg.echelon.harbor.HarborBlocks.CANTEEN);
            icon[Lab.T_LUNGS] = new ItemStack(gg.echelon.harbor.HarborBlocks.DIVING_HELMET);
            icon[Lab.T_TRADE] = new ItemStack(Items.GOLD_NUGGET);
            icon[Lab.T_STEWARD] = new ItemStack(Items.CHEST);
            headline = t(tr("harbor.ui.labo.desc"));
            hint = t(tr("harbor.ui.labo.hint"));
            researchLabel = HarborUi.bold(t(tr("harbor.ui.labo.research")));
            maxLabel = HarborUi.bold(t(tr("harbor.ui.labo.max")));
            busyLabel = HarborUi.bold(t(tr("harbor.ui.labo.busy")));
            noneLabel = t(tr("harbor.ui.labo.none"));
            pickLabel = t(tr("harbor.ui.labo.pick"));
            progressTitle = HarborUi.bold(t(tr("harbor.ui.labo.progress")));
            freeStr = tr("harbor.ui.labo.free");
            for (int i = 0; i < Lab.TRACKS; i++) {
                name[i] = HarborUi.bold(t(tr("harbor.ui.labo.track" + i).toUpperCase()));
                desc[i] = t(tr("harbor.ui.labo.tdesc" + i));
            }
        }
        balanceText = HarborUi.bold(t(COST_SYMBOL + " "
                + gg.echelon.harbor.game.Gold.format(d.balance())
                + (d.tokens() > 0
                        ? "  ·  " + tr("harbor.ui.labo.tokens") + " " + d.tokens() : "")));
        for (int i = 0; i < Lab.TRACKS; i++) {
            int lv = MathHelper.clamp(d.levels()[i], 0, Lab.MAX_LEVEL);
            pips[i] = t(pipString(lv));
            effect[i] = t(effectLine(i, lv));
            price[i] = lv >= Lab.MAX_LEVEL ? null
                    : t(COST_SYMBOL + " " + gg.echelon.harbor.game.Gold.format(Lab.COSTS[lv])
                        + " · " + human(Lab.DURATIONS_MIN[lv] * 60_000L));
            nameFitW[i] = descFitW[i] = effectFitW[i] = -1;
        }

        // ── caches ARMEMENT ──
        if (togResearch == null) {
            togResearch = HarborUi.bold(t(tr("harbor.ui.labo.sec.research").toUpperCase()));
            togArm = HarborUi.bold(t(tr("harbor.ui.labo.sec.arm").toUpperCase()));
            armHandTitle = HarborUi.bold(t(tr("harbor.ui.labo.arm.hand")));
            armGunTitle = HarborUi.bold(t(tr("harbor.ui.labo.arm.gun")));
            specHeader = HarborUi.bold(t(tr("harbor.ui.labo.arm.spec")));
            lockedText = t("🔒 " + tr("harbor.ui.labo.arm.locked"));
            confirmText = HarborUi.bold(t(tr("harbor.ui.labo.arm.confirm")));
            chosenText = HarborUi.bold(t(tr("harbor.ui.labo.arm.chosen")));
            rankMaxStr = tr("harbor.ui.labo.arm.rankmax");
            handIcon = new ItemStack(gg.echelon.harbor.HarborBlocks.HARPOON);
            gunIcon = new ItemStack(gg.echelon.harbor.HarborBlocks.HARPOON_GUN);
            for (int i = 0; i < Lab.ARM_TRACKS; i++) {
                armName[i] = HarborUi.bold(t(tr("harbor.ui.labo.arm.t" + i)));
            }
            for (int sIdx = 0; sIdx < 4; sIdx++) {
                String nm = tr("harbor.ui.labo.arm.s" + sIdx);
                specName[sIdx] = HarborUi.bold(t(nm));
                specNameStruck[sIdx] = Text.literal(nm)
                        .setStyle(HarborUi.BOLD.withStrikethrough(true));
                specDesc[sIdx] = t(tr("harbor.ui.labo.arm.sd" + sIdx));
            }
            specCostHand = HarborUi.bold(t(COST_SYMBOL + " "
                    + gg.echelon.harbor.game.Gold.format(Lab.SPEC_COST_HAND)));
            specCostGun = HarborUi.bold(t(COST_SYMBOL + " "
                    + gg.echelon.harbor.game.Gold.format(Lab.SPEC_COST_GUN)));
        }
        for (int i = 0; i < Lab.ARM_TRACKS; i++) {
            int r = MathHelper.clamp(d.arm()[i], 0, Lab.ARM_MAX);
            armStarsOn[i] = r == 0 ? null : t("★".repeat(r));
            armStarsOff[i] = r >= Lab.ARM_MAX ? null : t("★".repeat(Lab.ARM_MAX - r));
            armEffect[i] = t(armEffectLine(i, r));
            armPriceStr[i] = r >= Lab.ARM_MAX ? null
                    : COST_SYMBOL + " " + gg.echelon.harbor.game.Gold.format(Lab.ARM_COSTS[i][r]);
        }
        pendingSpec = -1;   // toute mise à jour serveur annule la confirmation en cours
    }

    /** « effet actuel → prochain rang » d'une piste d'armement, ou « (MAX) ». */
    private static String armEffectLine(int track, int r) {
        boolean max = r >= Lab.ARM_MAX;
        int n = max ? r : r + 1;
        return switch (track) {
            case Lab.A_SHARP -> max ? Lab.HAND_CD[r] + " ticks (MAX)"
                    : Lab.HAND_CD[r] + " → " + Lab.HAND_CD[n] + " ticks";
            case Lab.A_REACH -> max
                    ? (int) Lab.HAND_RANGE[r] + " · grappin " + (int) Lab.HAND_GRAB[r] + " (MAX)"
                    : (int) Lab.HAND_RANGE[r] + "→" + (int) Lab.HAND_RANGE[n]
                        + " · grappin " + (int) Lab.HAND_GRAB[r] + "→" + (int) Lab.HAND_GRAB[n];
            case Lab.A_MAG -> max ? Lab.GUN_SALVO[r] + " tirs/salve (MAX)"
                    : Lab.GUN_SALVO[r] + " → " + Lab.GUN_SALVO[n] + " tirs/salve";
            default -> max
                    ? (int) Lab.GUN_RANGE[r] + " · grappin " + (int) Lab.GUN_GRAB[r] + " (MAX)"
                    : (int) Lab.GUN_RANGE[r] + "→" + (int) Lab.GUN_RANGE[n]
                        + " · grappin " + (int) Lab.GUN_GRAB[r] + "→" + (int) Lab.GUN_GRAB[n];
        };
    }

    private static String pipString(int lv) {
        StringBuilder sb = new StringBuilder(5);
        for (int i = 0; i < Lab.MAX_LEVEL; i++) sb.append(i < lv ? '●' : '○');
        return sb.toString();
    }

    /** « effet actuel → effet au prochain niveau », ou « (MAX) » au plafond. */
    private static String effectLine(int track, int lv) {
        if (lv >= Lab.MAX_LEVEL) return fmtEffect(track, lv) + "  (MAX)";
        return fmtEffect(track, lv) + " → " + fmtEffect(track, lv + 1);
    }

    private static String fmtEffect(int track, int lv) {
        return switch (track) {
            case Lab.T_DRIFT -> "×" + trim(Lab.DRIFT_MUL[lv]);
            case Lab.T_BORDER -> "+" + Lab.BORDER_BONUS[lv] + " blocs";
            case Lab.T_LOOT -> "+" + Math.round(Lab.LOOT_BONUS[lv] * 100) + " %";
            case Lab.T_HARPOON -> "-" + Math.round((1f - Lab.PULL_MUL[lv]) * 100) + " %";
            case Lab.T_DOUBLE -> Math.round(Lab.DOUBLE_CHANCE[lv] * 100) + " %";
            case Lab.T_LEARN -> "+" + Math.round((Lab.XP_MUL[lv] - 1f) * 100) + " % XP";
            case Lab.T_CANTEEN -> "-" + Math.round((1f - Lab.THIRST_MUL[lv]) * 100) + " % soif";
            case Lab.T_LUNGS -> "+" + Lab.LUNGS_DEPTH[lv] + " blocs"
                    + (lv >= Lab.MAX_LEVEL ? " · air" : "");
            case Lab.T_TRADE -> "+" + Math.round((Lab.SELL_MUL[lv] - 1f) * 100) + " % vente";
            default -> "-" + Math.round((1f - Lab.KIT_CD_MUL[lv]) * 100) + " % délai";
        };
    }

    /** « 1,15 » sans zéros traînants (virgule française). */
    private static String trim(float v) {
        String s = String.format(java.util.Locale.FRANCE, "%.2f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** « 3 j 4 h » · « 2 h 14 min » · « 5 min 20 s » · « 45 s » (cf. KitsScreen). */
    private static String human(long ms) {
        long s = (ms + 999) / 1000;
        long d = s / 86400, h = (s % 86400) / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (d > 0) return h > 0 ? d + " j " + h + " h" : d + " j";
        if (h > 0) return m > 0 ? h + " h " + m + " min" : h + " h";
        if (m > 0) return sec > 0 ? m + " min " + sec + " s" : m + " min";
        return sec + " s";
    }

    /** temps restant + coût « terminer » : reconstruits SEULEMENT quand la
     *  seconde affichée change. */
    private void refreshCountdown(long remaining) {
        long key = remaining <= 0 ? -1 : remaining / 1000L;
        if (remainText != null && remainKey == key) return;
        remainKey = key;
        remainText = t(human(Math.max(0, remaining)));
        finishText = HarborUi.bold(t(tr("harbor.ui.labo.finish") + " · " + PREMIUM_SYMBOL + " "
                + gg.echelon.harbor.game.CoinZ.format(Lab.finishNowCost(Math.max(0, remaining)))));
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // layer sombre progressif (~150 ms, pattern KitsScreen/LotoScreen)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // panneau labo.png centré, ratio préservé — RÈGLE PARTAGÉE du mod
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // carte intérieure en coordonnées écran
        int ix = dx + (int) (CARD_L * s);
        int iw = (int) ((CARD_R - CARD_L) * s);
        int contentTop = dy + (int) (CONTENT_T * s);
        int contentBot = dy + (int) (CARD_B * s);
        int pad = Math.max(5, iw / 40);

        researchZones.clear();
        finishZone = null;

        int hx = ix + pad, hw = iw - pad * 2;

        if (data == null) {
            HarborLayout.label(ctx, textRenderer, t(tr("harbor.ui.labo.loading")),
                    hx, contentTop, hw, contentBot - contentTop, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, s);
            return;
        }

        // sous-titre à gauche, solde à droite — même ligne, sous le wordmark
        ctx.drawText(textRenderer, headline, hx, contentTop, INK_SOFT, false);
        ctx.drawText(textRenderer, balanceText,
                hx + hw - textRenderer.getWidth(balanceText), contentTop, INK_NAVY, false);

        // ── bascule RECHERCHES | ARMEMENT — pastilles centrées (pattern de la
        //    bascule Articles/Crafts du wiki), sur la ligne du sous-titre ──
        int togW = Math.min(190, hw / 2), togH = 12;
        int togX = hx + (hw - togW) / 2, togY = contentTop;
        int halfW = (togW - 3) / 2;
        HarborShaders.rrect(ctx, togX, togY, halfW, togH, togH / 2f,
                mode == Mode.RESEARCH ? 0xFF13314B : 0x3313314B);
        HarborShaders.rrect(ctx, togX + halfW + 3, togY, halfW, togH, togH / 2f,
                mode == Mode.ARM ? 0xFF13314B : 0x3313314B);
        ctx.drawText(textRenderer, togResearch,
                togX + (halfW - textRenderer.getWidth(togResearch)) / 2, togY + 2,
                mode == Mode.RESEARCH ? PLATE_CREAM : INK_NAVY, false);
        ctx.drawText(textRenderer, togArm,
                togX + halfW + 3 + (halfW - textRenderer.getWidth(togArm)) / 2, togY + 2,
                mode == Mode.ARM ? PLATE_CREAM : INK_NAVY, false);
        togZoneResearch = new int[]{togX, togY, togX + halfW, togY + togH};
        togZoneArm = new int[]{togX + halfW + 3, togY, togX + togW, togY + togH};

        // ── grille 3×2 : 5 cartes + panneau d'état ──
        int gridTop = contentTop + 13;
        int gridBot = contentBot - pad;

        // ── mode ARMEMENT : cartes harpon / harpon-fusil ──
        armZones.clear();
        if (mode == Mode.ARM) {
            renderArm(ctx, hx, gridTop, hw, gridBot, mouseX, mouseY);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, dw, s);
            return;
        }
        int gap = Math.max(4, iw / 90);
        int cellW = (hw - gap * 2) / 3;
        int cellH = (gridBot - gridTop - gap) / 2;
        int viewH = gridBot - gridTop;
        // 10 cartes en 2 colonnes DÉFILANTES (5 rangées, taille de carte
        // INCHANGÉE) + colonne de droite = panneau d'état FIXE, pleine hauteur.
        int cardAreaW = cellW * 2 + gap;
        int rowStep = cellH + gap;
        maxScroll = Math.max(0, 5 * rowStep - gap - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        svX = hx; svY = gridTop; svX2 = hx + cardAreaW; svY2 = gridBot; svStep = rowStep;

        long remaining = data.activeTrack() >= 0 ? endAt - now : 0;
        boolean busy = data.activeTrack() >= 0 && remaining > 0;
        if (data.activeTrack() >= 0) refreshCountdown(remaining);
        // recherche finie à l'écran : demande un refresh serveur (1×/s max —
        // le serveur peut mettre ~1 s à régler la fin, on ne le mitraille pas)
        if (data.activeTrack() >= 0 && remaining <= 0 && now - lastRefreshSent > 1000) {
            lastRefreshSent = now;
            ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_REFRESH, (byte) 0));
        }

        // ══ CLIPPING STRICT : rien ne sort de la fenêtre des cartes ══
        ctx.enableScissor(hx, gridTop, hx + cardAreaW, gridBot);

        // ── PASSE 1 : formes (plaques, slots, boutons) ──
        for (int i = 0; i < Lab.TRACKS; i++) {
            int cx = hx + (i % 2) * (cellW + gap);
            int cy = gridTop - (int) scroll + (i / 2) * rowStep;
            if (cy + cellH < gridTop || cy > gridBot) continue;   // hors viewport
            ctx.drawTexture(TEX_SHADOW, cx, cy, cellW, cellH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);

            int islot = 20;
            HarborShaders.rrect(ctx, cx + 5, cy + 5, islot, islot, 4, 0x3300121E);

            int lv = data.levels()[i];
            boolean max = lv >= Lab.MAX_LEVEL;
            // JETON crédité : l'amélioration est gratuite (et instantanée) —
            // le bouton s'active même sans Or, libellé « GRATUIT (jeton) ».
            boolean free = data.tokens() > 0;
            boolean afford = !max && (free || data.balance() >= Lab.COSTS[lv]);
            boolean enabled = !max && !busy && data.activeTrack() < 0 && afford;

            int bh = 13, bw = Math.min(cellW - 10, 96);
            int bx = cx + (cellW - bw) / 2, by = cy + cellH - bh - 5;
            boolean hov = enabled && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh)
                    && mouseY >= gridTop && mouseY <= gridBot;
            HarborLayout.button(ctx, textRenderer, bx, by, bw, bh,
                    max ? tr("harbor.ui.labo.max")
                            : data.activeTrack() == i && busy ? tr("harbor.ui.labo.busy")
                            : free ? freeStr
                            : tr("harbor.ui.labo.research"),
                    hov, enabled, HarborLayout.GREEN);
            // zone bornée au viewport : un bouton à moitié clippé n'est
            // cliquable que sur sa partie VISIBLE
            int zy1 = Math.max(by, gridTop), zy2 = Math.min(by + bh, gridBot);
            if (zy2 > zy1) researchZones.add(new int[]{bx, zy1, bx + bw, zy2, enabled ? i : -1});

            // liseré sur la carte en cours de recherche
            if (data.activeTrack() == i) {
                HarborShaders.outline(ctx, cx, cy, cellW, cellH, 6, 1.2f, 0xAA2AA88C);
            }
        }

        // ── PASSE 2 : items (flush obligatoire entre les passes) ──
        ctx.draw();
        for (int i = 0; i < Lab.TRACKS; i++) {
            int cx = hx + (i % 2) * (cellW + gap);
            int cy = gridTop - (int) scroll + (i / 2) * rowStep;
            if (cy + cellH < gridTop || cy > gridBot) continue;
            ctx.drawItem(icon[i], cx + 7, cy + 7);
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        for (int i = 0; i < Lab.TRACKS; i++) {
            int cx = hx + (i % 2) * (cellW + gap);
            int cy = gridTop - (int) scroll + (i / 2) * rowStep;
            if (cy + cellH < gridTop || cy > gridBot) continue;
            int tx = cx + 5 + 20 + 5, tw = cellW - (5 + 20 + 5) - 5;
            int bw2 = cellW - 12;
            if (nameFitW[i] != tw) { nameFitW[i] = tw; nameFit[i] = clipText(name[i], tw); }
            if (descFitW[i] != bw2) { descFitW[i] = bw2; descFit[i] = clipText(desc[i], bw2); }
            if (effectFitW[i] != bw2) { effectFitW[i] = bw2; effectFit[i] = clipText(effect[i], bw2); }
            ctx.drawText(textRenderer, nameFit[i], tx, cy + 6, PLATE_CREAM, false);
            ctx.drawText(textRenderer, pips[i], tx, cy + 16, data.levels()[i] > 0 ? PIP_ON : PIP_OFF, false);
            int yy = cy + 30;
            if (cellH >= 84) {
                ctx.drawText(textRenderer, descFit[i], cx + 6, yy, PLATE_SOFT, false);
                yy += 11;
            }
            ctx.drawText(textRenderer, effectFit[i], cx + 6, yy, PLATE_CREAM, false);
            if (price[i] != null) {
                ctx.drawText(textRenderer, price[i], cx + 6, yy + 11, GOLD, false);
            }
        }
        ctx.disableScissor();

        // ── scrollbar fine au bord droit de la zone des cartes ──
        if (maxScroll > 0) {
            int sbW = 3, sbX = hx + cardAreaW - sbW;
            int totalH = 5 * rowStep - gap;
            float thumbH = Math.max(12, viewH * (viewH / (float) totalH));
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sbX, gridTop, sbW, viewH, sbW / 2f, 0x3313314B);
            HarborShaders.rrect(ctx, sbX, gridTop + (int) ((viewH - thumbH) * pos), sbW,
                    (int) thumbH, sbW / 2f, 0xCC13314B);
        }

        // ══ PANNEAU D'ÉTAT — colonne de droite FIXE, toujours visible ══
        int scx = hx + 2 * (cellW + gap), scy = gridTop, panelH = viewH;
        ctx.drawTexture(TEX_SHADOW, scx, scy, cellW, panelH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        if (busy) {
            int barW = cellW - 16, barH = 5;
            int barX = scx + 8, barY = scy + panelH / 2 - 2;
            float frac = totalMs <= 0 ? 0f
                    : MathHelper.clamp(1f - remaining / (float) totalMs, 0f, 1f);
            HarborShaders.rrect(ctx, barX, barY, barW, barH, barH / 2f, BAR_TRACK);
            if (frac > 0.02f) {
                HarborShaders.rrect(ctx, barX, barY, (int) (barW * frac), barH, barH / 2f, BAR_FILL);
            }
            int fh = 13, fw = Math.min(cellW - 12, 150);
            int fx2 = scx + (cellW - fw) / 2, fy2 = scy + panelH - fh - 5;
            boolean canFinish = data.premiumBalance() >= Lab.finishNowCost(Math.max(0, remaining));
            boolean fhov = canFinish && HarborLayout.hit(mouseX, mouseY, fx2, fy2, fw, fh);
            HarborShaders.rrect(ctx, fx2, fy2, fw, fh, fh / 2f,
                    fhov ? 0xCC2AA88C : canFinish ? 0x8813314B : 0x4413314B);
            finishZone = new int[]{fx2, fy2, fx2 + fw, fy2 + fh, canFinish ? 1 : -1};

            HarborLayout.label(ctx, textRenderer, progressTitle, scx, scy + 8, cellW, 10, PLATE_CREAM);
            HarborLayout.label(ctx, textRenderer, activeName, scx, scy + 20, cellW, 10, PLATE_SOFT);
            HarborLayout.label(ctx, textRenderer, remainText, scx, scy + panelH / 2 + 5, cellW, 10, WAITING);
            fit(ctx, finishText, fx2, fy2, fw, fh, canFinish ? PLATE_CREAM : PLATE_SOFT);
        } else {
            HarborLayout.label(ctx, textRenderer, noneLabel, scx, scy + panelH / 2 - 12, cellW, 10, PLATE_CREAM);
            HarborLayout.label(ctx, textRenderer, pickLabel, scx, scy + panelH / 2, cellW, 10, PLATE_SOFT);
        }
        // renvoi discret vers l'arbre PR (/recherche), au bas de la carte
        ctx.drawText(textRenderer, hint, hx, contentBot - 9, INK_SOFT, false);

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « LABORATOIRE DE RECHERCHE » : EN DERNIER, par-dessus tout ──
        drawWordmark(ctx, dx, dy, dw, s);
    }

    // ══ RENDU — MODE ARMEMENT ═════════════════════════════════════════════

    /**
     * Deux grandes cartes (harpon / harpon-fusil) : icône ×2, 2 pistes en rangs
     * à étoiles (★ pleines = possédé, bouton d'achat = coût du prochain rang),
     * puis les deux tuiles de SPÉCIALISATION (verrouillées tant que les pistes
     * ne sont pas au rang max ; choix exclusif, confirmation en deux clics).
     * Même discipline que le reste de l'écran : passes formes → items → textes
     * jamais entrelacées, textes cachés à la réception du payload.
     */
    private void renderArm(DrawContext ctx, int hx, int top, int hw, int bot,
                           int mouseX, int mouseY) {
        int gap = Math.max(6, hw / 60);
        int colW = (hw - gap) / 2;
        int cardH = bot - top;
        int trackRowH = 38;
        long now = Util.getMeasuringTimeMs();
        if (pendingSpec >= 0 && now - pendingSpecAt > 4000) pendingSpec = -1;   // demande expirée

        // ── PASSE 1 : formes ──
        for (int w = 0; w < 2; w++) {
            int cx = hx + w * (colW + gap);
            int x = cx + 6, wIn = colW - 12;
            ctx.drawTexture(TEX_SHADOW, cx, top, colW, cardH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            HarborShaders.rrect(ctx, cx + 6, top + 6, 36, 36, 6, 0x3300121E);   // slot icône ×2

            int trackTop = top + 48;
            for (int tI = 0; tI < 2; tI++) {
                int track = w * 2 + tI;
                int rowY = trackTop + tI * trackRowH;
                int r = data.arm()[track];
                boolean max = r >= Lab.ARM_MAX;
                // JETON : le rang d'armement se paie aussi au jeton (gratuit)
                boolean free = data.tokens() > 0;
                boolean afford = !max && (free || data.balance() >= Lab.ARM_COSTS[track][r]);
                int bw = Math.min(84, wIn / 2 - 4), bh = 13;
                int bx = x + wIn - bw, by = rowY + 12;
                boolean hov = afford && HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
                HarborLayout.button(ctx, textRenderer, bx, by, bw, bh,
                        max ? rankMaxStr : free ? freeStr : armPriceStr[track],
                        hov, afford, HarborLayout.GREEN);
                armZones.add(new int[]{bx, by, bx + bw, by + bh, afford && !max ? track : -1});
            }

            // spécialisation : deux tuiles côte à côte
            int specTop = trackTop + 2 * trackRowH + 12;
            int tileH = Math.max(38, top + cardH - specTop - 6);
            int tileW = (wIn - 6) / 2;
            boolean unlocked = data.arm()[w * 2] >= Lab.ARM_MAX && data.arm()[w * 2 + 1] >= Lab.ARM_MAX;
            int chosen = w == 0 ? data.specHand() : data.specGun();
            long cost = w == 0 ? Lab.SPEC_COST_HAND : Lab.SPEC_COST_GUN;
            for (int sI = 0; sI < 2; sI++) {
                int code = w * 2 + sI;
                int tx2 = x + sI * (tileW + 6);
                boolean isChosen = chosen == (sI == 0 ? Lab.SPEC_A : Lab.SPEC_B);
                boolean isBarred = chosen != Lab.SPEC_NONE && !isChosen;
                boolean clickable = unlocked && chosen == Lab.SPEC_NONE && data.balance() >= cost;
                boolean hov2 = clickable && HarborLayout.hit(mouseX, mouseY, tx2, specTop, tileW, tileH);
                int bg = isChosen ? 0xCC2AA88C
                        : isBarred ? 0x5500121E
                        : hov2 ? 0xAA1E5A74
                        : unlocked && chosen == Lab.SPEC_NONE ? 0x8813314B
                        : 0x4413314B;
                HarborShaders.rrect(ctx, tx2, specTop, tileW, tileH, 6, bg);
                if (pendingSpec == code) {
                    HarborShaders.outline(ctx, tx2, specTop, tileW, tileH, 6, 1.4f, 0xFFF2B33D);
                } else if (isChosen) {
                    HarborShaders.outline(ctx, tx2, specTop, tileW, tileH, 6, 1.2f, 0xFF6BE8A2);
                }
                armZones.add(new int[]{tx2, specTop, tx2 + tileW, specTop + tileH,
                        clickable ? 10 + code : -1});
            }
        }

        // ── PASSE 2 : items (icône d'arme ×2, flush obligatoire entre passes) ──
        ctx.draw();
        for (int w = 0; w < 2; w++) {
            int cx = hx + w * (colW + gap);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(cx + 8, top + 8, 0);
            ctx.getMatrices().scale(2f, 2f, 1f);
            ctx.drawItem(w == 0 ? handIcon : gunIcon, 0, 0);
            ctx.getMatrices().pop();
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        for (int w = 0; w < 2; w++) {
            int cx = hx + w * (colW + gap);
            int x = cx + 6, wIn = colW - 12;
            ctx.drawText(textRenderer, w == 0 ? armHandTitle : armGunTitle,
                    cx + 48, top + 12, PLATE_CREAM, false);
            ctx.drawText(textRenderer, specHeader, cx + 48, top + 26, PLATE_SOFT, false);

            int trackTop = top + 48;
            for (int tI = 0; tI < 2; tI++) {
                int track = w * 2 + tI;
                int rowY = trackTop + tI * trackRowH;
                ctx.drawText(textRenderer, armName[track], x, rowY, PLATE_CREAM, false);
                // étoiles façon Kingdom Rush : pleines (or) puis vides (éteintes),
                // alignées à droite de la ligne du nom
                int onW = armStarsOn[track] == null ? 0 : textRenderer.getWidth(armStarsOn[track]);
                int offW = armStarsOff[track] == null ? 0 : textRenderer.getWidth(armStarsOff[track]);
                int sx = x + wIn - onW - offW;
                if (armStarsOn[track] != null) {
                    ctx.drawText(textRenderer, armStarsOn[track], sx, rowY, GOLD, false);
                }
                if (armStarsOff[track] != null) {
                    ctx.drawText(textRenderer, armStarsOff[track], sx + onW, rowY, PIP_OFF, false);
                }
                // effet « actuel → prochain », à gauche du bouton d'achat
                int bw = Math.min(84, wIn / 2 - 4);
                ctx.drawText(textRenderer, clipText(armEffect[track], wIn - bw - 8),
                        x, rowY + 15, PLATE_SOFT, false);
            }

            int specTop = trackTop + 2 * trackRowH + 12;
            int tileH = Math.max(38, top + cardH - specTop - 6);
            int tileW = (wIn - 6) / 2;
            boolean unlocked = data.arm()[w * 2] >= Lab.ARM_MAX && data.arm()[w * 2 + 1] >= Lab.ARM_MAX;
            int chosen = w == 0 ? data.specHand() : data.specGun();
            for (int sI = 0; sI < 2; sI++) {
                int code = w * 2 + sI;
                int tx2 = x + sI * (tileW + 6);
                boolean isChosen = chosen == (sI == 0 ? Lab.SPEC_A : Lab.SPEC_B);
                boolean isBarred = chosen != Lab.SPEC_NONE && !isChosen;
                // nom (barré + assombri si l'autre branche a été choisie)
                fit(ctx, isBarred ? specNameStruck[code] : specName[code],
                        tx2, specTop + 3, tileW, 10, isBarred ? PLATE_SOFT : PLATE_CREAM);
                fit(ctx, specDesc[code], tx2, specTop + 14, tileW, 10, PLATE_SOFT);
                // ligne d'état en bas de tuile
                Text state = isChosen ? chosenText
                        : isBarred ? null
                        : pendingSpec == code ? confirmText
                        : unlocked && chosen == Lab.SPEC_NONE ? (w == 0 ? specCostHand : specCostGun)
                        : lockedText;
                if (state != null) {
                    fit(ctx, state, tx2, specTop + tileH - 13, tileW, 10,
                            pendingSpec == code ? WAITING
                                    : isChosen ? PIP_ON
                                    : unlocked && chosen == Lab.SPEC_NONE ? GOLD : PLATE_SOFT);
                }
            }
        }
    }

    /** re-blit de la bande haute du PNG (cadre + wordmark graffiti + reflet),
     *  dessinée APRÈS tout le contenu : le logo n'est jamais recouvert. */
    private void drawWordmark(DrawContext ctx, int dx, int dy, int dw, float s) {
        int stripH = (int) (CONTENT_T * s);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, stripH, 0, 0, IMG_W, (int) CONTENT_T, IMG_W, IMG_H);
    }

    /** libellé centré et réduit pour tenir dans un bouton (cf. KitsScreen). */
    private void fit(DrawContext ctx, Text label, int x, int y, int w, int h, int color) {
        if (label == null) return;
        float sc = Math.min(1f, (w - 8) / (float) Math.max(1, textRenderer.getWidth(label)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w / 2f, y + h / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -textRenderer.getWidth(label) / 2,
                -textRenderer.fontHeight / 2, color, false);
        ctx.getMatrices().pop();
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    /** molette : défilement des cartes de recherche (borné, pattern KitsScreen). */
    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (mode == Mode.RESEARCH && maxScroll > 0
                && mx >= svX && mx <= svX2 && my >= svY && my <= svY2) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * svStep * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // bascule RECHERCHES | ARMEMENT
        if (togZoneResearch != null && mx >= togZoneResearch[0] && mx <= togZoneResearch[2]
                && my >= togZoneResearch[1] && my <= togZoneResearch[3]) {
            if (mode != Mode.RESEARCH) {
                mode = Mode.RESEARCH;
                pendingSpec = -1;
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            }
            return true;
        }
        if (togZoneArm != null && mx >= togZoneArm[0] && mx <= togZoneArm[2]
                && my >= togZoneArm[1] && my <= togZoneArm[3]) {
            if (mode != Mode.ARM) {
                mode = Mode.ARM;
                pendingSpec = -1;
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            }
            return true;
        }

        // mode ARMEMENT : achats de rang + choix de spécialisation
        if (mode == Mode.ARM) {
            for (int[] z : armZones) {
                if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    if (z[4] < 0) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
                    if (z[4] < 10) {   // achat de rang (instantané, validé serveur)
                        sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                        ClientPlayNetworking.send(new LabActionPayload(
                                LabActionPayload.OP_ARM_BUY, (byte) z[4]));
                        return true;
                    }
                    int code = z[4] - 10;   // tuile de spécialisation
                    if (pendingSpec == code) {   // 2e clic : confirmé (définitif !)
                        pendingSpec = -1;
                        sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.3f);
                        ClientPlayNetworking.send(new LabActionPayload(
                                LabActionPayload.OP_ARM_SPEC, (byte) code));
                    } else {                     // 1er clic : arme la confirmation
                        pendingSpec = code;
                        pendingSpecAt = Util.getMeasuringTimeMs();
                        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
                    }
                    return true;
                }
            }
            return super.mouseClicked(mx, my, button);
        }

        for (int[] z : researchZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (z[4] < 0) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_START, (byte) z[4]));
                return true;
            }
        }
        if (finishZone != null && mx >= finishZone[0] && mx <= finishZone[2]
                && my >= finishZone[1] && my <= finishZone[3]) {
            if (finishZone[4] < 0) { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f); return true; }
            sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.3f);
            ClientPlayNetworking.send(new LabActionPayload(LabActionPayload.OP_FINISH_NOW, (byte) 0));
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** tronque un libellé à {@code maxW} px avec « … » — ne réalloue QUE si le
     *  texte déborde réellement (pattern KitsScreen). */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        String s = src.getString();
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
