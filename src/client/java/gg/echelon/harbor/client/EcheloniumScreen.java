package gg.echelon.harbor.client;

import gg.echelon.harbor.network.EcheloniumDataPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /echelonium — ECHELONIUM : la ressource de prestige et son CLASSEMENT.
 * Refonte sur le PNG de la direction ({@code textures/gui/echelonium/}), même
 * exception DA que {@link RaftScreen}, {@link KitsScreen} et {@link DungeonsScreen} :
 * le panneau vient du PNG (ratio natif), tout le reste est du kit
 * HarborUi/HarborShaders/HarborLayout.
 *
 * <h2>Géométrie du PNG — MESURÉE au pixel, ne pas ré-estimer</h2>
 * <pre>
 *   image                3731 x 2058
 *   cadre opaque         X 241..3341   Y 362..2057      (centre X = 1791)
 *   carte intérieure     X 356..3206   Y 533..1927      (vert moyen #59B083)
 *   wordmark + 2 gemmes  X 980..2526, descente MAX Y = 742
 *        - lettres du centre (X 1680..1780) : ne descendent qu'à Y = 635
 *        - les DEUX gemmes taillées plongent, elles, jusqu'à Y = 742
 * </pre>
 *
 * <p><b>Le PNG n'est pas centré sur son canevas</b> : 241 px de vide à gauche
 * mais 390 px à droite. Un centrage naïf sur {@code IMG_W} décalerait le cadre
 * de 75 px source vers la droite. On centre donc sur {@link #FRAME_CX}.</p>
 *
 * <h2>Protection du wordmark</h2>
 * <p>Le wordmark est CUIT dans le PNG : il ne doit jamais être recouvert. Le
 * re-blit se fait à la toute fin de {@link #render}, et il est <b>découpé en
 * deux morceaux</b> (leçon {@link DungeonsScreen}) :</p>
 * <ol>
 *   <li>bande pleine largeur {@code Y 0..536} — cadre, liseré navy et haut du
 *       wordmark, au-dessus de la carte : rien d'utile là-dessous ;</li>
 *   <li>colonne centrale {@code X 950..2560 / Y 536..768} — la seule zone où le
 *       wordmark et les gemmes mordent réellement sur la carte.</li>
 * </ol>
 * <p>Ce découpage libère deux POCHES latérales (X 356..950 et X 2560..3206,
 * Y 533..768) que le centre gaspillerait : elles portent le rang et le total de
 * points. Une bande pleine largeur les aurait effacées.</p>
 */
public class EcheloniumScreen extends Screen {

    // ══ ASSETS ════════════════════════════════════════════════════════════
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/echelonium/echelonium.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (MESURÉES, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 2058;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    // ── géométrie SOURCE, en pixels d'echelonium.png ──────────────────────
    /** centre horizontal du CADRE (≠ centre de l'image : 390 px de vide à droite). */
    private static final float FRAME_CX = 1791;
    /** carte intérieure plate (#59B083), liseré navy exclu. */
    private static final float CARD_L = 356, CARD_R = 3206, CARD_T = 533, CARD_B = 1927;
    /** bande 1 du re-blit : tout ce qui est au-dessus de la carte. */
    private static final int STRIP_TOP_H = 536;
    /** bande 2 : colonne centrale portant la descente wordmark + gemmes.
     *  Mesuré : contenu X 980..2526, descente max Y 742. Marges incluses. */
    private static final int WORD_L = 950, WORD_R = 2560, WORD_BOT = 768;

    // ══ ENCRES ════════════════════════════════════════════════════════════
    /** navy du liseré de l'asset — 5,6:1 sur la carte #59B083 (calculé WCAG). */
    private static final int INK_NAVY = 0xFF0E2845;
    private static final int INK_SOFT = 0xBB0E2845;
    private static final int INK_FAINT = 0x880E2845;
    private static final int PLATE_CREAM = 0xFFF4F9FC;   // texte sur plaque shadow
    private static final int PLATE_SOFT = 0xCCC7DAE6;
    private static final int PLATE_FAINT = 0x99C7DAE6;
    private static final int MINT = 0xFFE2FFF7;          // menthe claire de l'asset
    private static final int GOLD = 0xFFF2B33D;
    private static final int SILVER = 0xFFC9D6DE;
    private static final int BRONZE = 0xFFD79A6A;
    private static final int GAUGE_TRACK = 0x440E2845;
    private static final int SELF_TINT = 0x33E2FFF7;
    private static final int SELF_LINE = 0xCCE2FFF7;
    private static final int TRACK = 0x330E2845;
    private static final int THUMB = 0xCC0E2845;

    // ══ FAÇADE MONNAIE ════════════════════════════════════════════════════
    // ⚠️ POINT DE REBRANCHEMENT UNIQUE. La scission CoinZ / Or (game/Gold.java)
    // est en cours dans un autre chantier : cet écran ne référence AUCUNE classe
    // d'économie. Le jour où la scission atterrit, seules ces deux lignes changent.
    /** prix de vente au marché, en dur dans {@code Market.sellHand} (12 / unité). */
    private static final int SELL_UNIT = 12;
    private static final String MONEY_NAME = "CoinZ";
    private static String money(long n) { return n + " " + MONEY_NAME; }

    // ══ ÉTAT SERVEUR ══════════════════════════════════════════════════════
    private final EcheloniumDataPayload data;

    // ══ CACHES (zéro allocation par frame) ════════════════════════════════
    private Text[] rowName = new Text[0];
    private Text[] rowPts = new Text[0];
    private Text[] rowRank = new Text[0];
    private int[] rowRankColor = new int[0];
    private boolean[] rowSelf = new boolean[0];
    /** version tronquée « … » du pseudo + largeur pour laquelle elle a été calculée. */
    private Text[] rowNameFit = new Text[0];
    private int[] rowNameFitW = new int[0];

    private Text hStatus, hBoard, lblPoints, lblRank, valPoints, valRank,
            goalText, emptyText, loadingText, selfName, selfPts, selfRank,
            hWhere, hUse;
    private Text[] whereLines, useLines;
    private Text[] whereFit, useFit;
    private int[] whereFitW, useFitW;
    /** troncatures « … » mémorisées : recalculées SEULEMENT quand la largeur
     *  disponible change (redimensionnement), jamais à chaque frame. */
    private Text goalFit, selfNameFit;
    private int goalFitW = -1, selfNameFitW = -1;
    private final Text[] pocketFit = new Text[2];
    private final int[] pocketFitW = {-1, -1};

    /** index de MA ligne dans le top affiché, -1 si je suis hors du top. */
    private int selfIdx = -1;
    /** progression vers le rang du dessus : [0,1]. -1 = pas de jauge. */
    private float goal = -1f;

    // ══ ANIMATION / DÉFILEMENT ════════════════════════════════════════════
    private long openedAt;
    private boolean opened;
    private float scroll, maxScroll;
    private int rowStep = 22;
    private int[] listRect;   // {x, y, w, h} de la fenêtre de liste

    public EcheloniumScreen(EcheloniumDataPayload data) {
        super(Text.translatable("harbor.ui.echelonium.title"));
        this.data = data;
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** construit TOUS les caches. Appelé une fois, jamais pendant le rendu. */
    private void buildCache() {
        int n = data == null ? 0 : data.names().size();
        rowName = new Text[n];
        rowPts = new Text[n];
        rowRank = new Text[n];
        rowRankColor = new int[n];
        rowSelf = new boolean[n];
        rowNameFit = new Text[n];
        rowNameFitW = new int[n];

        String me = client != null && client.player != null
                ? client.player.getGameProfile().getName() : null;

        for (int i = 0; i < n; i++) {
            String nm = data.names().get(i);
            rowName[i] = HarborUi.bold(t(nm));
            rowPts[i] = t(num(data.points().get(i)) + " ✦");
            rowRank[i] = HarborUi.bold(t(i == 0 ? "①" : i == 1 ? "②" : i == 2 ? "③" : "" + (i + 1)));
            rowRankColor[i] = i == 0 ? GOLD : i == 1 ? SILVER : i == 2 ? BRONZE : PLATE_SOFT;
            rowSelf[i] = me != null && me.equals(nm);
            if (rowSelf[i]) selfIdx = i;
            rowNameFitW[i] = -1;
        }

        int mine = data == null ? 0 : data.mine();
        int myRank = data == null ? 0 : data.myRank();

        hStatus = HarborUi.bold(t(tr("harbor.ui.echelonium.status")));
        hBoard = HarborUi.bold(t(tr("harbor.ui.echelonium.board")));
        lblPoints = t(tr("harbor.ui.echelonium.points"));
        lblRank = t(tr("harbor.ui.echelonium.rank_label"));
        valPoints = HarborUi.bold(t(num(mine)));
        valRank = HarborUi.bold(t("#" + myRank));
        emptyText = t(tr("harbor.ui.echelonium.empty"));
        loadingText = t(tr("harbor.ui.echelonium.loading"));
        selfName = HarborUi.bold(t(me == null ? tr("harbor.ui.echelonium.you") : me));
        selfPts = t(num(mine) + " ✦");
        selfRank = HarborUi.bold(t("#" + myRank));

        // ── objectif : combien de points pour passer devant ? ──────────────
        // Tout se déduit du payload existant (top 10 + mine + myRank) : AUCUNE
        // extension de EcheloniumDataPayload n'a été nécessaire.
        if (mine <= 0 && n == 0) {
            goal = -1f;
            goalText = t(tr("harbor.ui.echelonium.unranked"));
        } else if (myRank <= 1 && mine > 0) {
            goal = 1f;
            goalText = t(tr("harbor.ui.echelonium.leader"));
        } else if (selfIdx > 0) {                       // dans le top, pas premier
            int target = data.points().get(selfIdx - 1);
            int need = Math.max(1, target - mine + 1);
            goal = MathHelper.clamp(mine / (float) Math.max(1, target), 0f, 1f);
            goalText = t(tr("harbor.ui.echelonium.need", num(need), "" + (myRank - 1)));
        } else if (n > 0) {                             // hors du top affiché
            int target = data.points().get(n - 1);
            int need = Math.max(1, target - mine + 1);
            goal = MathHelper.clamp(mine / (float) Math.max(1, target), 0f, 1f);
            goalText = t(tr("harbor.ui.echelonium.need_top", num(need), "" + n));
        } else {
            goal = -1f;
            goalText = t(tr("harbor.ui.echelonium.unranked"));
        }

        // ── encart informatif : STRICTEMENT ce que le code fait vraiment ────
        // minerai  → FloorOres (filons du fond), Islands.oreVein (falaises
        //            d'abysses), DungeonBuilder (salles) ; +1 point par bloc miné
        // lingot   → DriftEntity (bouées), Crates, TreasureMapItem
        // usages   → Market.sellHand (12 / unité), Research (composant),
        //            Prestige (+100 points par étoile)
        hWhere = HarborUi.bold(t(tr("harbor.ui.echelonium.where")));
        hUse = HarborUi.bold(t(tr("harbor.ui.echelonium.use")));
        whereLines = new Text[]{
                t("• " + tr("harbor.ui.echelonium.where1")),
                t("• " + tr("harbor.ui.echelonium.where2")),
                t("• " + tr("harbor.ui.echelonium.where3")),
                t("• " + tr("harbor.ui.echelonium.where4"))};
        useLines = new Text[]{
                t("• " + tr("harbor.ui.echelonium.use1", money(SELL_UNIT))),
                t("• " + tr("harbor.ui.echelonium.use2")),
                t("• " + tr("harbor.ui.echelonium.use3")),
                t("• " + tr("harbor.ui.echelonium.use4"))};
        whereFit = new Text[whereLines.length];
        useFit = new Text[useLines.length];
        whereFitW = new int[whereLines.length];
        useFitW = new int[useLines.length];
        java.util.Arrays.fill(whereFitW, -1);
        java.util.Arrays.fill(useFitW, -1);
    }

    /** « 1 240 » — espace fine insécable tous les 3 chiffres. */
    private static String num(int v) {
        String s = Integer.toString(Math.abs(v));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) sb.append(' ');
            sb.append(s.charAt(i));
        }
        return (v < 0 ? "-" : "") + sb;
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            buildCache();                                // client.player dispo ici
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render(), sinon super.render()
        // le repeindrait par-dessus l'UI.
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif (~150 ms, comme LotoScreen / KitsScreen) ──
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau : ÉCHELLE PARTAGÉE (identique Raft/Loto/Kits/Wiki/Donjon) ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        // centrage sur le CADRE, pas sur le canevas (390 px de vide à droite)
        int dx = Math.round(width / 2f - FRAME_CX * s);
        int dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // ── carte intérieure, en coordonnées écran ──
        int cx0 = dx + (int) (CARD_L * s);
        int cx1 = dx + (int) (CARD_R * s);
        int cardW = cx1 - cx0;
        int pad = Math.max(4, cardW / 60);

        // POCHES latérales : libres parce que le re-blit du wordmark est découpé
        int pocketTop = dy + (int) (CARD_T * s) + pad;
        int pocketBot = dy + (int) (WORD_BOT * s);
        int pocketLX = cx0 + pad, pocketLR = dx + (int) (WORD_L * s) - pad;
        int pocketRX = dx + (int) (WORD_R * s) + pad, pocketRR = cx1 - pad;

        int contentTop = pocketBot + pad;
        int contentBot = dy + (int) (CARD_B * s) - pad;
        int contentH = Math.max(0, contentBot - contentTop);

        // deux colonnes : statut + encart à gauche, classement à droite
        int gut = Math.max(5, cardW / 46);
        int lx = cx0 + pad;
        int lw = (int) ((cardW - pad * 2 - gut) * 0.44f);
        int rx = lx + lw + gut;
        int rw = cx1 - pad - rx;

        // ── état de chargement (le payload est normalement toujours là) ──
        if (data == null) {
            HarborLayout.label(ctx, textRenderer, loadingText == null ? t("…") : loadingText,
                    cx0, contentTop, cardW, contentH, INK_SOFT);
            super.render(ctx, mouseX, mouseY, delta);
            drawWordmark(ctx, dx, dy, s);
            return;
        }

        // ══ POCHES : rang à gauche, points à droite ═══════════════════════
        drawPocket(ctx, pocketLX, pocketTop, pocketLR - pocketLX, pocketBot - pocketTop,
                lblRank, valRank, GOLD, 0);
        drawPocket(ctx, pocketRX, pocketTop, pocketRR - pocketRX, pocketBot - pocketTop,
                lblPoints, valPoints, MINT, 1);

        // ══ COLONNE GAUCHE ════════════════════════════════════════════════
        int ly = contentTop;
        ctx.drawText(textRenderer, hStatus, lx, ly, INK_NAVY, false);
        ly += 11;

        // jauge de progression vers le rang du dessus
        if (goal >= 0f) {
            int gh = Math.max(5, Math.min(8, lw / 34));
            HarborShaders.rrect(ctx, lx, ly, lw, gh, gh / 2f, GAUGE_TRACK);
            int fw = Math.max(gh, (int) (lw * goal));
            HarborShaders.rrect(ctx, lx, ly, fw, gh, gh / 2f, MINT);
            HarborShaders.outline(ctx, lx, ly, lw, gh, gh / 2f, 1.0f, INK_SOFT);
            ly += gh + 3;
        }
        if (goalFitW != lw) { goalFitW = lw; goalFit = fitText(goalText, lw); }
        ctx.drawText(textRenderer, goalFit, lx, ly, INK_SOFT, false);
        ly += 11 + pad;

        // encart informatif : plaque shadow, occupe le reste de la colonne
        int infoH = Math.max(0, contentBot - ly);
        if (infoH > 14) {
            ctx.drawTexture(TEX_SHADOW, lx, ly, lw, infoH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            ctx.draw();
            drawInfo(ctx, lx + 6, ly + 5, lw - 12, infoH - 8);
        }

        // ══ COLONNE DROITE : le classement ════════════════════════════════
        ctx.drawText(textRenderer, hBoard, rx, contentTop, INK_NAVY, false);
        int listTop = contentTop + 11;

        int rowH = MathHelper.clamp((int) (rw * 0.062f), 12, 20);
        int rowGap = Math.max(2, rowH / 7);
        rowStep = rowH + rowGap;

        // ligne « TOI » ÉPINGLÉE, réservée en bas : visible même hors du top
        int selfH = rowH;
        int selfY = contentBot - selfH;
        int listBot = selfY - rowGap - 2;
        int viewH = Math.max(0, listBot - listTop);
        listRect = new int[]{rx, listTop, rw, viewH};

        int n = data.names().size();
        if (n == 0) {
            HarborLayout.label(ctx, textRenderer, emptyText, rx, listTop, rw, viewH, INK_SOFT);
        } else {
            int total = n * rowStep - rowGap;
            // BORNES recalculées à chaque frame (la fenêtre peut changer de taille)
            maxScroll = Math.max(0, total - viewH);
            scroll = MathHelper.clamp(scroll, 0, maxScroll);
            boolean bar = maxScroll > 0;
            int barW = bar ? 3 : 0;
            int rowW = rw - (bar ? barW + 3 : 0);

            int first = MathHelper.clamp((int) (scroll / rowStep), 0, n - 1);
            int last = MathHelper.clamp((int) ((scroll + viewH) / rowStep), 0, n - 1);

            // ══ CLIPPING STRICT : aucune ligne ne sort de la fenêtre ══
            ctx.enableScissor(rx, listTop, rx + rw, listTop + viewH);

            // ── PASSE 1 : plaques et surbrillances ──
            for (int i = first; i <= last; i++) {
                int ry = listTop - (int) scroll + i * rowStep;
                ctx.drawTexture(TEX_SHADOW, rx, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
                if (rowSelf[i]) {
                    HarborShaders.rrect(ctx, rx, ry, rowW, rowH, 4, SELF_TINT);
                    HarborShaders.outline(ctx, rx, ry, rowW, rowH, 4, 1.0f, SELF_LINE);
                }
            }
            ctx.draw();

            // ── PASSE 2 : textes (jamais entrelacée avec les formes) ──
            int rankW = Math.max(12, rowH);
            for (int i = first; i <= last; i++) {
                int ry = listTop - (int) scroll + i * rowStep;
                int ty = ry + (rowH - HarborLayout.TEXT_H) / 2;
                HarborLayout.label(ctx, textRenderer, rowRank[i], rx + 2, ry, rankW, rowH, rowRankColor[i]);
                int nx = rx + 2 + rankW + 3;
                int nw = rowW - (nx - rx) - 6 - textRenderer.getWidth(rowPts[i]) - 6;
                if (rowNameFitW[i] != nw) { rowNameFitW[i] = nw; rowNameFit[i] = fitText(rowName[i], nw); }
                ctx.drawText(textRenderer, rowNameFit[i], nx, ty, PLATE_CREAM, false);
                HarborLayout.right(ctx, textRenderer, rowPts[i], rx + rowW - 5, ty,
                        HarborLayout.TEXT_H, rowSelf[i] ? MINT : PLATE_SOFT);
            }
            ctx.disableScissor();

            // barre de défilement fine, à droite de la liste
            if (bar) {
                int sx = rx + rw - barW;
                float frac = viewH / (float) total;
                float thumbH = Math.max(10, viewH * frac);
                float pos = scroll / maxScroll;
                HarborShaders.rrect(ctx, sx, listTop, barW, viewH, barW / 2f, TRACK);
                HarborShaders.rrect(ctx, sx, listTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
            }
        }

        // ── ligne « TOI » épinglée : toujours visible, même hors du top ──
        ctx.drawTexture(TEX_SHADOW, rx, selfY, rw, selfH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        HarborShaders.rrect(ctx, rx, selfY, rw, selfH, 4, SELF_TINT);
        HarborShaders.outline(ctx, rx, selfY, rw, selfH, 4, 1.2f, SELF_LINE);
        ctx.draw();
        {
            int ty = selfY + (selfH - HarborLayout.TEXT_H) / 2;
            int rankW = Math.max(12, selfH);
            HarborLayout.label(ctx, textRenderer, selfRank, rx + 2, selfY, rankW, selfH, MINT);
            int nx = rx + 2 + rankW + 3;
            int nw = rw - (nx - rx) - 6 - textRenderer.getWidth(selfPts) - 6;
            if (selfNameFitW != nw) { selfNameFitW = nw; selfNameFit = fitText(selfName, nw); }
            ctx.drawText(textRenderer, selfNameFit, nx, ty, PLATE_CREAM, false);
            HarborLayout.right(ctx, textRenderer, selfPts, rx + rw - 5, ty, HarborLayout.TEXT_H, MINT);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark : EN DERNIER, par-dessus tout le contenu ──
        drawWordmark(ctx, dx, dy, s);
    }

    /**
     * Re-blit du wordmark, DÉCOUPÉ EN DEUX. Les gemmes plongent à Y = 742 alors
     * que les lettres du centre s'arrêtent à Y = 635 : une bande pleine largeur
     * jusqu'à 768 aurait effacé 235 px source de carte utilisable de chaque côté.
     * On ne repeint donc que ce qui porte réellement de l'encre.
     */
    private void drawWordmark(DrawContext ctx, int dx, int dy, float s) {
        // 1) bande pleine largeur : cadre, liseré et haut du wordmark
        ctx.drawTexture(TEX_PANEL, dx, dy, (int) (IMG_W * s), (int) (STRIP_TOP_H * s),
                0, 0, IMG_W, STRIP_TOP_H, IMG_W, IMG_H);
        // 2) colonne centrale : la descente wordmark + gemmes sur la carte.
        // Les bords écran sont dérivés par le MÊME arrondi que le reste de la
        // mise en page (poches, contentTop) : ni couture ni jour d'un pixel.
        int x0 = dx + (int) (WORD_L * s), x1 = dx + (int) (WORD_R * s);
        int y0 = dy + (int) (STRIP_TOP_H * s), y1 = dy + (int) (WORD_BOT * s);
        ctx.drawTexture(TEX_PANEL, x0, y0, x1 - x0, y1 - y0,
                WORD_L, STRIP_TOP_H, WORD_R - WORD_L, WORD_BOT - STRIP_TOP_H, IMG_W, IMG_H);
    }

    /** poche latérale : un intitulé discret et une grande valeur, sans plaque
     *  (la carte est claire — une plaque sombre écraserait le wordmark voisin). */
    private void drawPocket(DrawContext ctx, int x, int y, int w, int h,
                            Text label, Text value, int accent, int slot) {
        if (w < 26 || h < 14) return;
        HarborShaders.rrect(ctx, x, y, w, h, Math.min(6, h / 3f), 0x220E2845);
        HarborShaders.outline(ctx, x, y, w, h, Math.min(6, h / 3f), 1.0f, 0x550E2845);
        ctx.draw();
        // ÉCHELLES GUI 3x/4x : la poche tombe sous 26 px de haut — l'intitulé et
        // la valeur passent alors sur UNE ligne au lieu d'être empilés.
        if (h < 26) {
            int ty = y + (h - HarborLayout.TEXT_H) / 2;
            int lw2 = w - textRenderer.getWidth(value) - 10;
            if (pocketFitW[slot] != lw2) { pocketFitW[slot] = lw2; pocketFit[slot] = fitText(label, lw2); }
            ctx.drawText(textRenderer, pocketFit[slot], x + 4, ty, INK_FAINT, false);
            HarborLayout.right(ctx, textRenderer, value, x + w - 4, ty, HarborLayout.TEXT_H, accent);
            return;
        }
        int lw2 = w - 8;
        if (pocketFitW[slot] != lw2) { pocketFitW[slot] = lw2; pocketFit[slot] = fitText(label, lw2); }
        ctx.drawText(textRenderer, pocketFit[slot], x + 4, y + 3, INK_FAINT, false);
        drawScaled(ctx, value, x + 4, y + 12, w - 8, h - 15, accent);
    }

    /** valeur mise en avant : agrandie tant que la poche le permet. */
    private void drawScaled(DrawContext ctx, Text txt, int x, int y, int w, int h, int color) {
        int tw = Math.max(1, textRenderer.getWidth(txt));
        float sc = Math.min(w / (float) tw, h / (float) textRenderer.fontHeight);
        sc = MathHelper.clamp(sc, 1.0f, 2.0f);
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, txt, 0, 0, color, false);
        ctx.getMatrices().pop();
    }

    /** encart « où en trouver / à quoi ça sert » — texte statique, vérifié dans
     *  le code (FloorOres, Islands, DungeonBuilder, DriftEntity, Crates,
     *  TreasureMapItem, Market, Research, Prestige). */
    private void drawInfo(DrawContext ctx, int x, int y, int w, int h) {
        int line = 10, cy = y, bot = y + h;
        if (cy + line > bot) return;
        ctx.drawText(textRenderer, hWhere, x, cy, MINT, false);
        cy += line + 1;
        for (int i = 0; i < whereLines.length && cy + line <= bot; i++) {
            if (whereFitW[i] != w) { whereFitW[i] = w; whereFit[i] = fitText(whereLines[i], w); }
            ctx.drawText(textRenderer, whereFit[i], x, cy, PLATE_SOFT, false);
            cy += line;
        }
        cy += 4;
        if (cy + line > bot) return;
        ctx.drawText(textRenderer, hUse, x, cy, MINT, false);
        cy += line + 1;
        for (int i = 0; i < useLines.length && cy + line <= bot; i++) {
            if (useFitW[i] != w) { useFitW[i] = w; useFit[i] = fitText(useLines[i], w); }
            ctx.drawText(textRenderer, useFit[i], x, cy, PLATE_FAINT, false);
            cy += line;
        }
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (listRect != null
                && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            scroll = MathHelper.clamp(scroll - (float) vAmount * rowStep * 0.7f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    // ══ UTILITAIRES ═══════════════════════════════════════════════════════

    /** tronque avec « … » — ne réalloue QUE si le texte déborde réellement. */
    private Text fitText(Text src, int maxW) {
        if (src == null) return t("");
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        String s = src.getString();
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(
                Text.literal(sb + "…").setStyle(src.getStyle())) > maxW) {
            sb.setLength(sb.length() - 1);
        }
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
