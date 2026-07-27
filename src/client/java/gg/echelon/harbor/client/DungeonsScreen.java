package gg.echelon.harbor.client;

import gg.echelon.harbor.game.DungeonTypes;
import gg.echelon.harbor.network.DungeonDataPayload;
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
 * /donjons — LES DONJONS, refonte sur le PNG de la direction
 * ({@code textures/gui/donjon/donjon.png}). Exception DA assumée, comme
 * {@link RaftScreen}, {@link LotoScreen} et {@link KitsScreen} : panneau et
 * plaques = drawTexture aux ratios natifs ; textes, pastilles, surbrillances et
 * boutons = kit HarborUi / HarborShaders / HarborLayout.
 *
 * <p><b>Le panneau est PAYSAGE et déjà découpé en deux colonnes</b> — on suit
 * l'asset au lieu de le combattre :</p>
 * <ul>
 *   <li><b>colonne gauche</b> (vert-menthe FONCÉ) : progression globale
 *       « n / 10 » puis la LISTE défilante des 10 donjons, une plaque
 *       {@code shadow.png} par entrée (icône, nom, difficulté, état) ;</li>
 *   <li><b>colonne droite</b> (menthe claire) : la FICHE du donjon sélectionné
 *       — ou le classement TOP ÉCUMEURS — et le bouton d'action, grisé avec sa
 *       raison quand il est indisponible.</li>
 * </ul>
 *
 * <p><b>Le wordmark graffiti « DONJON » est ICI À GAUCHE</b> (et non centré
 * comme sur les autres écrans) : il plonge sur la colonne de gauche jusqu'à
 * Y = 764 source. Protection = le patron validé sur {@link KitsScreen} : on
 * re-blitte la bande du PNG qui le porte APRÈS tout le contenu. Comme il n'est
 * qu'à gauche, la bande re-blittée s'arrête à la frontière des deux colonnes
 * (X = 1913 source) — sinon elle recouvrirait aussi la fiche de droite.</p>
 */
public class DungeonsScreen extends Screen {

    // ══ ASSETS ════════════════════════════════════════════════════════════
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/donjon/donjon.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (MESURÉES au pixel, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    // ── géométrie SOURCE du panneau, en pixels de donjon.png ──────────────
    /** colonne gauche, vert-menthe FONCÉ (RGB 121,200,174) : X 356..1889, Y 456..1872. */
    private static final float L_X0 = 356, L_X1 = 1889, L_BOT = 1864;
    /** le wordmark graffiti descend jusqu'à Y = 764 sur TOUTE la largeur de la
     *  colonne gauche → aucun contenu au-dessus de cette ligne. */
    private static final float WORDMARK_BOT = 764, L_TOP = 790;
    /** colonne droite, menthe CLAIRE (RGB 183,253,231) : X 1913..3271. */
    private static final float R_X0 = 1913, R_X1 = 3271, R_TOP = 456, R_BOT = 1900;
    /** bande à re-blitter : le wordmark + le haut de la colonne gauche, RIEN de
     *  la colonne droite (elle commence exactement à X = R_X0). */
    private static final int STRIP_W = (int) R_X0, STRIP_H = 790;

    // ══ ENCRES ════════════════════════════════════════════════════════════
    private static final int INK_NAVY = 0xFF13314B;      // texte sur la menthe
    private static final int INK_SOFT = 0xB313314B;      // secondaire sur la menthe
    private static final int INK_FAINT = 0x7713314B;     // intitulés de la fiche
    private static final int PLATE_CREAM = 0xFFF4F9FC;   // texte sur une plaque shadow
    private static final int PLATE_SOFT = 0xCCC7DAE6;    // secondaire sur plaque
    private static final int DONE = 0xFF6BE8A2;          // donjon terminé
    private static final int RUNNING = 0xFFF2B33D;       // donjon en cours
    private static final int NEVER = 0x88C7DAE6;         // jamais tenté
    private static final int SEL_EDGE = 0xCC2AA88C;      // liseré de la sélection
    private static final int TRACK = 0x3313314B;
    private static final int THUMB = 0xCC13314B;
    private static final int BAR_FILL = 0xFF1E8A6E;
    private static final int BTN_OFF = 0x99404F5C;       // voile du bouton grisé

    // ══ ÉTAT ══════════════════════════════════════════════════════════════
    private final DungeonDataPayload data;
    private int selected = 0;
    /** 0 = FICHE du donjon, 1 = TOP ÉCUMEURS (l'ancien onglet « classement »). */
    private int pane = 0;

    private long openedAt;
    private boolean opened;
    private float scroll, maxScroll;
    private int rowStep = 20;

    // ── caches construits UNE fois (zéro allocation par frame) ────────────
    private final Text[] nameText = new Text[DungeonTypes.ALL.length];
    private final Text[] starsText = new Text[DungeonTypes.ALL.length];
    private final Text[] multText = new Text[DungeonTypes.ALL.length];
    private final Text[] crewText = new Text[DungeonTypes.ALL.length];
    private final Text[] bossText = new Text[DungeonTypes.ALL.length];
    private final Text[] coinzText = new Text[DungeonTypes.ALL.length];
    private final Text[] mineText = new Text[DungeonTypes.ALL.length];
    private final Text[] serverText = new Text[DungeonTypes.ALL.length];
    private final Text[] stateFull = new Text[DungeonTypes.ALL.length];
    private final int[] stateColor = new int[DungeonTypes.ALL.length];
    private final ItemStack[] icon = new ItemStack[DungeonTypes.ALL.length];
    private final ItemStack[][] rewards = new ItemStack[DungeonTypes.ALL.length][];
    private Text progressText, actionLabel, tabSheet, tabTop, topEmpty, reasonText;
    private Text lbDiff, lbLoot, lbMine, lbServer, lbBoss, lbCrew, lbRewards, lbCoinz;
    private Text stNever, stRunning;
    private int doneTypes;
    /** 0 = disponible · 1 = une run est déjà en cours · 2 = pas de permission portail. */
    private int blockedReason;

    // ── caches dépendant de la LARGEUR (recalculés si la mise en page bouge) ─
    private final Text[] rowNameFit = new Text[DungeonTypes.ALL.length];
    private final int[] rowNameFitW = new int[DungeonTypes.ALL.length];
    private Text dName, dSlogan, dCrewFit, dBossFit;
    private int detailW = -1, detailSel = -1;

    /** classement : libellés figés à la réception (≤ 5 lignes, jamais réalloués). */
    private Text[] topMedal = new Text[0], topPts = new Text[0], topName = new Text[0];
    private int topNameW = -1;

    // ── zones cliquables : tableaux ALLOUÉS UNE FOIS, réécrits en place à
    // chaque frame (une liste de int[] neufs par frame, c'est 10 objets/frame).
    private final int[][] rowZones = new int[DungeonTypes.ALL.length][5];
    private final boolean[] rowVisible = new boolean[DungeonTypes.ALL.length];
    private final int[] listRectBuf = new int[4];
    private final int[] actionZoneBuf = new int[5];
    private final int[] sheetTabBuf = new int[4], topTabBuf = new int[4];
    private int[] listRect, actionZone, sheetTabZone, topTabZone;
    private ItemStack tooltipStack;

    public DungeonsScreen(DungeonDataPayload data) {
        super(Text.translatable("harbor.ui.dungeons.title"));
        this.data = data;
        buildCaches();
    }

    // ══ CACHES ════════════════════════════════════════════════════════════

    /** tout ce qui ne dépend QUE du payload : construit une seule fois, jamais
     *  pendant le rendu. Le payload d'un écran /donjons ne change pas de sa vie
     *  (il est envoyé à l'ouverture) — aucun de ces Text n'a à être revu. */
    private void buildCaches() {
        actionLabel = HarborUi.bold(t(tr("harbor.ui.dungeons.open_portal")));
        tabSheet = HarborUi.bold(t(tr("harbor.ui.dungeons.tab.sheet")));
        tabTop = HarborUi.bold(t(tr("harbor.ui.dungeons.tab.top")));
        topEmpty = t(tr("harbor.ui.dungeons.top_empty"));
        lbDiff = t(tr("harbor.ui.dungeons.difficulty"));
        lbLoot = t(tr("harbor.ui.dungeons.loot"));
        lbMine = t(tr("harbor.ui.dungeons.your_clears"));
        lbServer = t(tr("harbor.ui.dungeons.server_clears"));
        lbBoss = t(tr("harbor.ui.dungeons.boss"));
        lbCrew = t(tr("harbor.ui.dungeons.crew"));
        lbRewards = t(tr("harbor.ui.dungeons.rewards"));
        lbCoinz = t(tr("harbor.ui.dungeons.bounty"));
        // marqueurs d'état COMPACTS : ils vivent dans la colonne de droite des
        // lignes, et aux grandes échelles GUI la ligne n'a que ~170 px de large.
        // Le libellé long des états vit dans la fiche, pas dans la liste.
        stNever = t("—");
        stRunning = HarborUi.bold(t("◆"));

        doneTypes = 0;
        for (int i = 0; i < DungeonTypes.ALL.length; i++) {
            DungeonTypes.DType dt = DungeonTypes.ALL[i];
            int mine = mineClears(i);
            if (mine > 0) doneTypes++;

            nameText[i] = HarborUi.bold(t((i + 1) + ".  " + dt.name()));
            starsText[i] = t("☠".repeat(stars(dt.rewardMult())));
            multText[i] = t("×" + dt.rewardMult());
            mineText[i] = t(mine + " ✔");
            // libellé d'état EN TOUTES LETTRES : réservé à la fiche, où il y a
            // la place (dans la liste, seul le marqueur compact tient).
            stateFull[i] = HarborUi.bold(t(
                    data != null && data.activeType() == i ? "◆ " + tr("harbor.ui.dungeons.state.active")
                            : mine > 0 ? "✔ " + tr("harbor.ui.dungeons.state.done")
                            : "— " + tr("harbor.ui.dungeons.state.never")));
            stateColor[i] = data != null && data.activeType() == i ? RUNNING
                    : mine > 0 ? 0xFF1E8A6E : INK_SOFT;
            serverText[i] = t(String.valueOf(serverClears(i)));
            // BOSS : la FOSSE DU KRAKEN (type 4) échange le Capitaine contre un
            // jeune kraken — c'est la règle de Dungeons.startBoss().
            bossText[i] = t(i == 4 ? tr("harbor.ui.dungeons.boss.kraken")
                    : tr("harbor.ui.dungeons.boss.captain"));

            StringBuilder mobs = new StringBuilder();
            for (var mt : dt.mobs()) {
                if (mobs.length() > 0) mobs.append(" · ");
                mobs.append(Text.translatable(mt.getTranslationKey()).getString());
            }
            crewText[i] = t(mobs.toString());

            // icône représentative : le bloc d'accent de l'arène — la donnée
            // existe déjà dans DType, inutile d'ajouter un champ « icône ».
            icon[i] = new ItemStack(dt.accent());

            // butin attendu : mêmes formules que Dungeons.win(), à la difficulté
            // 1 (celle des portails par défaut), donc « ordre de grandeur ».
            float mult = dt.rewardMult();
            List<ItemStack> rw = new ArrayList<>(4);
            rw.add(new ItemStack(Items.EMERALD, Math.max(1, Math.round(18 * mult))));
            rw.add(new ItemStack(Items.DIAMOND, Math.max(1, Math.round(3 * mult))));
            rw.add(new ItemStack(gg.echelon.harbor.HarborBlocks.PLAN));
            rw.add(new ItemStack(Items.TRIDENT));
            rewards[i] = rw.toArray(new ItemStack[0]);

            coinzText[i] = t(gg.echelon.harbor.game.CoinZ.SYMBOL + " "
                    + gg.echelon.harbor.game.CoinZ.format(Math.round(200 * mult)));
        }
        progressText = HarborUi.bold(t(tr("harbor.ui.dungeons.progress",
                doneTypes, DungeonTypes.ALL.length)));

        int tn = data == null ? 0 : data.topNames().size();
        topMedal = new Text[tn];
        topPts = new Text[tn];
        topName = new Text[tn];
        for (int i = 0; i < tn; i++) {
            topMedal[i] = t(i == 0 ? "①" : i == 1 ? "②" : i == 2 ? "③" : (i + 1) + ".");
            topPts[i] = t(data.topClears().get(i) + " ✔");
        }
        topNameW = -1;

        blockedReason = data == null ? 0
                : data.activeType() >= 0 ? 1
                : !data.canPortal() ? 2 : 0;
        reasonText = blockedReason == 1 ? t(tr("harbor.ui.dungeons.busy"))
                : blockedReason == 2 ? t(tr("harbor.ui.dungeons.no_perm")) : null;
    }

    /** TES clears sur ce type — 0 si le serveur n'envoie pas le détail. */
    private int mineClears(int i) {
        if (data == null) return 0;
        List<Integer> l = data.myClearsByType();
        return l != null && i < l.size() ? l.get(i) : 0;
    }

    /** clears de ce type sur TOUT le serveur (champ historique du payload). */
    private int serverClears(int i) {
        if (data == null) return 0;
        List<Integer> l = data.clearsByType();
        return l != null && i < l.size() ? l.get(i) : 0;
    }

    private int activeType() { return data == null ? -1 : data.activeType(); }

    private static int stars(float mult) {
        return MathHelper.clamp(Math.round((mult - 1f) * 4f) + 1, 1, 5);
    }

    /** textes de la fiche qui dépendent de la largeur : recalculés seulement
     *  quand la sélection OU la largeur de la colonne change. */
    private void buildDetail(int sel, int w) {
        if (detailSel == sel && detailW == w) return;
        detailSel = sel;
        detailW = w;
        DungeonTypes.DType dt = DungeonTypes.ALL[sel];
        dName = HarborUi.bold(t(clip(dt.name(), w)));
        dSlogan = t(clip("« " + dt.slogan() + " »", w));
        int valW = w - valueX(w);
        dCrewFit = clipText(crewText[sel], valW);
        dBossFit = clipText(bossText[sel], valW);
    }

    /** colonne des valeurs de la fiche (les intitulés tiennent à gauche). */
    private int valueX(int w) { return Math.min(w / 2, 88); }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            // sélection d'ouverture : le donjon en cours s'il y en a un
            if (activeType() >= 0 && activeType() < DungeonTypes.ALL.length) selected = activeType();
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        // la mise en page dépend de la taille de fenêtre : on invalide les
        // caches largeur-dépendants à chaque resize plutôt que par frame.
        detailW = -1;
        java.util.Arrays.fill(rowNameFitW, -1);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : le layer sombre est peint en tête de render() (fondu ~150 ms).
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu (~150 ms, cf. LotoScreen)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau donjon.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // RaftScreen / LotoScreen / KitsScreen : mêmes deux fractions, donc même
        // taille relative pour tous les panneaux du mod, à toute échelle GUI.
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        java.util.Arrays.fill(rowVisible, false);
        actionZone = null; sheetTabZone = null; topTabZone = null; tooltipStack = null;

        int pad = Math.max(3, (int) (44 * s));

        // ── colonne GAUCHE (menthe foncée) : progression + liste ──────────
        int lx = dx + (int) (L_X0 * s);
        int lw = (int) ((L_X1 - L_X0) * s);
        int lTop = dy + (int) (L_TOP * s);
        int lBot = dy + (int) (L_BOT * s);
        renderList(ctx, lx + pad, lTop, lw - pad * 2, lBot - lTop, mouseX, mouseY);

        // ── colonne DROITE (menthe claire) : fiche ou classement + action ──
        int rx = dx + (int) (R_X0 * s);
        int rw = (int) ((R_X1 - R_X0) * s);
        int rTop = dy + (int) (R_TOP * s);
        int rBot = dy + (int) (R_BOT * s);
        renderDetail(ctx, rx + pad, rTop + pad, rw - pad * 2, rBot - rTop - pad * 2, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « DONJON » : EN DERNIER, et SEULEMENT sur la moitié
        // gauche — il ne peut plus jamais être recouvert, et la fiche de droite
        // n'est pas effacée au passage.
        drawWordmark(ctx, dx, dy, s);

        // ── infobulle vanilla de la récompense survolée : tout à la fin ──
        if (tooltipStack != null && !tooltipStack.isEmpty()) {
            ctx.drawItemTooltip(textRenderer, tooltipStack, mouseX, mouseY);
        }
    }

    /** re-blit de la bande du PNG qui porte le wordmark graffiti. Il est ICI À
     *  GAUCHE : la bande s'arrête à la frontière des colonnes (X = 1913 source),
     *  donc elle couvre le logo + le haut de la liste, jamais la fiche. */
    private void drawWordmark(DrawContext ctx, int dx, int dy, float s) {
        ctx.drawTexture(TEX_PANEL, dx, dy, (int) (STRIP_W * s), (int) (STRIP_H * s),
                0, 0, STRIP_W, STRIP_H, IMG_W, IMG_H);
    }

    // ── COLONNE GAUCHE ────────────────────────────────────────────────────

    private void renderList(DrawContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        if (w <= 4 || h <= 4) { listRect = null; return; }

        // bandeau de progression : « n / 10 donjons terminés » + jauge
        int lh = textRenderer.fontHeight;
        ctx.drawText(textRenderer, progressText, x, y, INK_NAVY, false);
        int barY = y + lh + 2, barH = Math.max(2, h / 60);
        HarborShaders.rrect(ctx, x, barY, w, barH, barH / 2f, TRACK);
        if (doneTypes > 0) {
            HarborShaders.rrect(ctx, x, barY, w * doneTypes / (float) DungeonTypes.ALL.length,
                    barH, barH / 2f, BAR_FILL);
        }

        int listTop = barY + barH + Math.max(2, (int) (h * 0.03f));
        int viewH = Math.max(0, y + h - listTop);
        listRectBuf[0] = x; listRectBuf[1] = listTop; listRectBuf[2] = w; listRectBuf[3] = viewH;
        listRect = listRectBuf;
        if (viewH <= 4) return;

        int n = DungeonTypes.ALL.length;
        // hauteur de ligne : on essaie de faire tenir les 10 donjons, sans jamais
        // descendre sous le lisible ni monter au-dessus du raisonnable.
        int rowH = MathHelper.clamp(Math.min(viewH / n - 3, (int) (w * 0.085f)), 14, 34);
        int rowGap = Math.max(2, rowH / 8);
        rowStep = rowH + rowGap;
        int total = n * rowStep - rowGap;

        maxScroll = Math.max(0, total - viewH);
        scroll = MathHelper.clamp(scroll, 0, maxScroll);
        boolean bar = maxScroll > 0;
        int barW = bar ? Math.max(2, (int) (w * 0.014f)) : 0;
        int rowW = w - (bar ? barW + 3 : 0);

        int first = MathHelper.clamp((int) (scroll / rowStep), 0, n - 1);
        int last = MathHelper.clamp((int) ((scroll + viewH) / rowStep), 0, n - 1);
        int active = activeType();

        // ══ CLIPPING STRICT : aucune ligne ne sort de la fenêtre ══
        ctx.enableScissor(x, listTop, x + w, listTop + viewH);

        // ── PASSE 1 : formes et textures ──
        for (int i = first; i <= last; i++) {
            int ry = listTop - (int) scroll + i * rowStep;
            boolean sel = i == selected;
            boolean hover = HarborLayout.hit(mouseX, mouseY, x, ry, rowW, rowH)
                    && mouseY >= listTop && mouseY <= listTop + viewH;
            ctx.drawTexture(TEX_SHADOW, x, ry, rowW, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            if (sel) {
                HarborShaders.rrect(ctx, x, ry, rowW, rowH, rowH / 4f, 0x2EFFFFFF);
                HarborShaders.outline(ctx, x, ry, rowW, rowH, rowH / 4f, 1.2f, SEL_EDGE);
            } else if (hover) {
                HarborShaders.rrect(ctx, x, ry, rowW, rowH, rowH / 4f, 0x1AFFFFFF);
            }
            int isz = Math.min(16, rowH - 4);
            HarborShaders.rrect(ctx, x + 3, ry + (rowH - isz) / 2, isz, isz, 3, 0x3300121E);
            int[] z = rowZones[i];
            z[0] = x; z[1] = ry; z[2] = x + rowW; z[3] = ry + rowH; z[4] = i;
            rowVisible[i] = true;
        }

        // ── PASSE 2 : items (flush obligatoire entre les passes, cf.
        // BuildToolScreen : mêler drawItem et du texte sans draw() casse l'ordre)
        ctx.draw();
        for (int i = first; i <= last; i++) {
            int ry = listTop - (int) scroll + i * rowStep;
            int isz = Math.min(16, rowH - 4);
            drawItemScaled(ctx, icon[i], x + 3, ry + (rowH - isz) / 2, isz);
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        for (int i = first; i <= last; i++) {
            int ry = listTop - (int) scroll + i * rowStep;
            int isz = Math.min(16, rowH - 4);
            int tx = x + 3 + isz + 4;
            boolean twoLines = rowH >= 24;

            // état, calé à DROITE : colonne d'état alignée d'une ligne à l'autre
            Text state = i == active ? stRunning : mineClears(i) > 0 ? mineText[i] : stNever;
            int stateColor = i == active ? RUNNING : mineClears(i) > 0 ? DONE : NEVER;
            int stateW = textRenderer.getWidth(state);
            int stateX = x + rowW - 4 - stateW;
            HarborLayout.right(ctx, textRenderer, state, x + rowW - 4, ry, rowH, stateColor);

            int nameW = stateX - 5 - tx;
            if (rowNameFitW[i] != nameW) {
                rowNameFitW[i] = nameW;
                rowNameFit[i] = clipText(nameText[i], nameW);
            }
            if (twoLines) {
                ctx.drawText(textRenderer, rowNameFit[i], tx, ry + 4, PLATE_CREAM, false);
                ctx.drawText(textRenderer, starsText[i], tx, ry + rowH - 12, PLATE_SOFT, false);
            } else {
                HarborLayout.left(ctx, textRenderer, rowNameFit[i], tx, ry, rowH, PLATE_CREAM);
            }
        }
        ctx.disableScissor();

        // ── barre de défilement fine, à droite de la liste ──
        if (bar) {
            int sx = x + w - barW;
            float thumbH = Math.max(10, viewH * (viewH / (float) total));
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, listTop, barW, viewH, barW / 2f, TRACK);
            HarborShaders.rrect(ctx, sx, listTop + (viewH - thumbH) * pos, barW, thumbH, barW / 2f, THUMB);
        }
    }

    // ── COLONNE DROITE ────────────────────────────────────────────────────

    private void renderDetail(DrawContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        if (w <= 8 || h <= 16) return;
        int lh = textRenderer.fontHeight + 2;

        // ── deux pastilles : FICHE / TOP ÉCUMEURS (l'ancien onglet classement)
        int tabH = MathHelper.clamp((int) (h * 0.055f), 11, 16);
        int tw = (w - 4) / 2;
        boolean hov0 = HarborLayout.hit(mouseX, mouseY, x, y, tw, tabH);
        boolean hov1 = HarborLayout.hit(mouseX, mouseY, x + tw + 4, y, tw, tabH);
        pill(ctx, tabSheet, x, y, tw, tabH, pane == 0, hov0);
        pill(ctx, tabTop, x + tw + 4, y, tw, tabH, pane == 1, hov1);
        sheetTabBuf[0] = x; sheetTabBuf[1] = y; sheetTabBuf[2] = x + tw; sheetTabBuf[3] = y + tabH;
        topTabBuf[0] = x + tw + 4; topTabBuf[1] = y;
        topTabBuf[2] = x + tw * 2 + 4; topTabBuf[3] = y + tabH;
        sheetTabZone = sheetTabBuf;
        topTabZone = topTabBuf;

        int top = y + tabH + Math.max(3, lh / 2);
        int bot = y + h;

        // ── bouton d'action réservé en bas (fiche seulement) ──
        if (pane == 0) {
            int bh = MathHelper.clamp((int) (h * 0.085f), 13, 24);
            int reasonH = reasonText == null ? 0 : lh;
            int by = bot - bh;
            boolean enabled = blockedReason == 0;
            boolean bhov = enabled && HarborLayout.hit(mouseX, mouseY, x, by, w, bh);
            ctx.drawTexture(TEX_SHADOW, x, by, w, bh, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            if (bhov) HarborShaders.rrect(ctx, x + 1, by + 1, w - 2, bh - 2, bh / 3f, 0x33FFFFFF);
            if (!enabled) HarborShaders.rrect(ctx, x + 1, by + 1, w - 2, bh - 2, bh / 3f, BTN_OFF);
            fit(ctx, actionLabel, x, by, w, bh, enabled ? PLATE_CREAM : PLATE_SOFT);
            actionZoneBuf[0] = x; actionZoneBuf[1] = by;
            actionZoneBuf[2] = x + w; actionZoneBuf[3] = by + bh;
            actionZoneBuf[4] = enabled ? 1 : 0;
            actionZone = actionZoneBuf;
            if (reasonText != null) {
                HarborLayout.label(ctx, textRenderer, reasonText, x, by - reasonH, w, reasonH, INK_SOFT);
            }
            bot = by - reasonH - Math.max(2, lh / 3);
        }

        int viewH = Math.max(0, bot - top);
        if (viewH <= 4) return;
        // rien ne déborde du panneau, quelle que soit l'échelle GUI
        ctx.enableScissor(x, top, x + w, top + viewH);
        if (pane == 0) renderSheet(ctx, x, top, w, viewH, mouseX, mouseY);
        else renderTop(ctx, x, top, w, viewH);
        ctx.disableScissor();
    }

    /** la FICHE : tout ce que l'ancien écran montrait, plus le boss, le butin
     *  attendu (items à infobulle vanilla) et les clears serveur. */
    private void renderSheet(DrawContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        int sel = selected;
        buildDetail(sel, w);
        int lh = textRenderer.fontHeight + 2;
        int vx = valueX(w);
        int cy = y;

        ctx.drawText(textRenderer, dName, x, cy, INK_NAVY, false);
        cy += lh + 1;
        ctx.drawText(textRenderer, dSlogan, x, cy, INK_SOFT, false);
        cy += lh + 1;
        ctx.drawText(textRenderer, stateFull[sel], x, cy, stateColor[sel], false);
        cy += lh + 2;
        HarborShaders.rrect(ctx, x, cy, w, 1, 0, INK_FAINT);
        cy += 4;

        cy = statLine(ctx, lbDiff, starsText[sel], x, cy, vx, lh);
        cy = statLine(ctx, lbLoot, multText[sel], x, cy, vx, lh);
        cy = statLine(ctx, lbMine, mineText[sel], x, cy, vx, lh);
        cy = statLine(ctx, lbServer, serverText[sel], x, cy, vx, lh);
        cy = statLine(ctx, lbBoss, dBossFit, x, cy, vx, lh);
        cy = statLine(ctx, lbCoinz, coinzText[sel], x, cy, vx, lh);

        cy += 3;
        ctx.drawText(textRenderer, lbCrew, x, cy, INK_FAINT, false);
        cy += lh;
        ctx.drawText(textRenderer, dCrewFit, x, cy, INK_NAVY, false);
        cy += lh + 4;

        // ── BUTIN ATTENDU : cases + items + quantités, en trois passes ──
        ctx.drawText(textRenderer, lbRewards, x, cy, INK_FAINT, false);
        cy += lh;
        ItemStack[] rw = rewards[sel];
        int cell = MathHelper.clamp(w / 8, 14, 20), gap = Math.max(1, cell / 8);
        if (cy + cell <= y + h) {
            for (int i = 0; i < rw.length; i++) {
                int cx = x + i * (cell + gap);
                if (cx + cell > x + w) break;
                HarborShaders.rrect(ctx, cx, cy, cell, cell, 3, 0x2613314B);
            }
            ctx.draw();
            for (int i = 0; i < rw.length; i++) {
                int cx = x + i * (cell + gap);
                if (cx + cell > x + w) break;
                drawItemScaled(ctx, rw[i], cx + 1, cy + 1, cell - 2);
                if (HarborLayout.hit(mouseX, mouseY, cx, cy, cell, cell)) tooltipStack = rw[i];
            }
            ctx.draw();
            for (int i = 0; i < rw.length; i++) {
                int cx = x + i * (cell + gap);
                if (cx + cell > x + w) break;
                if (cell >= 18) ctx.drawItemInSlot(textRenderer, rw[i], cx + 1, cy + 1);
            }
        }
    }

    /** une ligne « INTITULÉ …… valeur » de la fiche. Renvoie l'ordonnée suivante. */
    private int statLine(DrawContext ctx, Text label, Text value, int x, int y, int vx, int lh) {
        ctx.drawText(textRenderer, label, x, y, INK_FAINT, false);
        ctx.drawText(textRenderer, value, x + vx, y, INK_NAVY, false);
        return y + lh;
    }

    /** l'ancien onglet CLASSEMENT, devenu le second volet de la colonne droite. */
    private void renderTop(DrawContext ctx, int x, int y, int w, int h) {
        if (data == null || data.topNames().isEmpty()) {
            HarborLayout.label(ctx, textRenderer, topEmpty, x, y, w, h, INK_SOFT);
            return;
        }
        int rowH = MathHelper.clamp((int) (h * 0.14f), 14, 26);
        int step = rowH + Math.max(2, rowH / 8);
        // les pseudos ne sont retronqués que si la largeur de colonne a changé
        if (topNameW != w) {
            topNameW = w;
            for (int i = 0; i < topName.length; i++) {
                int nw = (w - 10) - textRenderer.getWidth(topPts[i]) - 6 - 22;
                topName[i] = t(clip(data.topNames().get(i), nw));
            }
        }
        // PASSE 1 : plaques — PASSE 2 : textes (jamais entrelacées)
        int rows = 0;
        for (int i = 0; i < topName.length; i++) {
            int ry = y + i * step;
            if (ry + rowH > y + h) break;
            ctx.drawTexture(TEX_SHADOW, x, ry, w, rowH, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
            rows++;
        }
        for (int i = 0; i < rows; i++) {
            int ry = y + i * step;
            HarborLayout.left(ctx, textRenderer, topMedal[i], x + 5, ry, rowH,
                    i < 3 ? HarborLayout.GOLD : PLATE_SOFT);
            HarborLayout.right(ctx, textRenderer, topPts[i], x + w - 5, ry, rowH, HarborLayout.GOLD);
            HarborLayout.left(ctx, textRenderer, topName[i], x + 22, ry, rowH, PLATE_CREAM);
        }
    }

    /** libellé centré et réduit pour tenir dans une plaque (patron KitsScreen). */
    private void fit(DrawContext ctx, Text label, int x, int y, int w, int h, int color) {
        float sc = Math.min(1f, (w - 6) / (float) Math.max(1, textRenderer.getWidth(label)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w / 2f, y + h / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -textRenderer.getWidth(label) / 2,
                -textRenderer.fontHeight / 2, color, false);
        ctx.getMatrices().pop();
    }

    /** pastille d'onglet de la colonne droite. */
    private void pill(DrawContext ctx, Text label, int x, int y, int w, int h,
                      boolean on, boolean hover) {
        HarborShaders.rrect(ctx, x, y, w, h, h / 2f, on ? 0xFF13314B : hover ? 0x3313314B : 0x1A13314B);
        HarborLayout.label(ctx, textRenderer, label, x, y, w, h, on ? PLATE_CREAM : INK_SOFT);
    }

    /** drawItem à une taille arbitraire (les lignes descendent sous 16 px aux
     *  grandes échelles GUI ; sans mise à l'échelle l'icône déborderait). */
    private void drawItemScaled(DrawContext ctx, ItemStack st, int x, int y, int size) {
        if (st == null || st.isEmpty()) return;
        if (size >= 16) { ctx.drawItem(st, x, y); return; }
        float sc = size / 16f;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawItem(st, 0, 0);
        ctx.getMatrices().pop();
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

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (in(sheetTabZone, mx, my) && pane != 0) {
            pane = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        if (in(topTabZone, mx, my) && pane != 1) {
            pane = 1;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 0.9f);
            return true;
        }
        // la liste ne réagit que DANS sa fenêtre (une ligne à moitié défilée ne
        // doit pas être cliquable par sa partie hors cadre)
        if (listRect != null
                && HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            for (int i = 0; i < rowZones.length; i++) {
                if (!rowVisible[i] || !in(rowZones[i], mx, my)) continue;
                if (i != selected) {
                    selected = i;
                    pane = 0;
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                }
                return true;
            }
        }
        if (in(actionZone, mx, my)) {
            if (actionZone[4] == 0) {          // grisé : la raison est déjà affichée
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.7f);
                return true;
            }
            // COMPORTEMENT HISTORIQUE conservé au caractère près
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.0f);
            if (client != null) {
                client.setScreen(new net.minecraft.client.gui.screen.ChatScreen(
                        "/portail creer mondonjon " + (selected + 1)));
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    /** version « Text » : ne réalloue QUE si le texte déborde réellement. */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        return Text.literal(clip(src.getString(), maxW)).setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
