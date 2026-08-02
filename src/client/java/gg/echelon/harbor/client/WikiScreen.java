package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * WIKI / GUIDE in-game — refonte sur le PNG de la direction
 * ({@code textures/gui/wiki/wiki.png}). Exception DA assumée, comme
 * {@link RaftScreen}, {@link LotoScreen} et {@link KitsScreen} : le panneau est
 * une texture au ratio natif ; textes, plaques, pastilles et surbrillances
 * restent au kit HarborUi/HarborShaders.
 *
 * <p>Panneau PAYSAGE menthe. Deux colonnes dans la grande zone vert-menthe :
 * à GAUCHE le sommaire (barre de recherche + liste des articles, défilante et
 * clippée), à DROITE l'article actif (texte défilant, clippé). Le wordmark
 * graffiti « WIKI » est <b>intégré au PNG</b> et plonge sur la carte : la bande
 * haute de la texture est <b>re-blittée en dernier</b> par-dessus tout le
 * contenu (patron validé sur {@link KitsScreen}) — le logo ne peut donc jamais
 * être recouvert.</p>
 *
 * <p>Le contenu est 100 % statique et traduit ({@code harbor.wiki.*.body}) :
 * chaque ligne du corps est balisée — {@code "# "} = sous-titre, {@code "> "} =
 * astuce, sinon paragraphe — puis mise à la ligne automatiquement à la largeur
 * de la colonne.</p>
 */
public class WikiScreen extends Screen {

    // ── ASSETS ────────────────────────────────────────────────────────────
    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/wiki/wiki.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");

    /** dimensions natives des PNG (mesurées, ne pas ré-estimer). */
    private static final int IMG_W = 3731, IMG_H = 1981;
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    /** grande zone intérieure vert-menthe (RGB 121,200,174), en pixels SOURCE.
     *  Mesurée au pixel : x 356..3227, bas 1876 ; le haut « nu » est à 403 mais
     *  le wordmark graffiti plonge dessus. */
    private static final float CARD_L = 356, CARD_R = 3227, CARD_B = 1876;
    /** descente RÉELLE maximale des pointes du wordmark, mesurée par balayage
     *  colonne par colonne : 640 (au plus bas vers x≈2058). Aucun contenu au-
     *  dessus de cette ligne — et c'est aussi la hauteur de la bande re-blittée. */
    private static final float CONTENT_T = 656;
    /** bande gauche libre de wordmark (x 356..1106 : descente max 518) — le
     *  titre display s'y glisse juste au-dessus des colonnes. */
    private static final float HEAD_FREE_R = 1106;

    // ── encres sur la menthe (fond clair → encre navy) ────────────────────
    private static final int INK = 0xFF13314B;          // texte principal
    private static final int INK_SOFT = 0xB313314B;     // secondaire
    private static final int INK_FAINT = 0x8813314B;    // tertiaire (pied de page)
    private static final int BODY = 0xFF16344C;         // corps d'article
    private static final int TIP = 0xFF0A6552;          // astuce « ◆ »
    private static final int PLATE_CREAM = 0xFFF4F9FC;  // texte sur plaque shadow
    private static final int HOVER = 0x2213314B;        // survol de ligne
    private static final int FIELD_BG = 0x5913314B;     // creux de la barre de recherche
    private static final int TRACK = 0x2613314B;        // piste de scrollbar
    private static final int THUMB = 0xAA13314B;        // curseur de scrollbar

    /** une catégorie : accent + clés i18n (nom d'onglet + corps de page). */
    private record Category(int accent, String key) {}

    private static final Category[] CATS = {
            new Category(CYAN,   "start"),
            new Category(TEAL,   "loop"),
            new Category(ORANGE, "explore"),
            new Category(LILAC,  "progress"),
            new Category(YELLOW, "commands"),
            // Systèmes qui n'avaient AUCUNE documentation en jeu jusqu'ici.
            // AJOUTÉS À LA FIN : les index 0..4 voyagent dans WikiOpenPayload
            // et sont cités par l'onboarding — les décaler casserait les liens.
            new Category(LILAC,  "lab"),
            new Category(TEAL,   "runes"),
            new Category(ORANGE, "relics"),
            new Category(CYAN,   "tower"),
            new Category(GREEN,  "accessories"),
    };

    // ── encres PROPRES au navigateur de crafts (fond menthe clair) ────────
    private static final int SLOT_DEEP = 0x2E13314B;    // creux de case
    private static final int SLOT_EDGE = 0x2213314B;    // liseré de case
    private static final int CELL_HOVER = 0x4413314B;   // case survolée
    private static final int CELL_HARBOR = 0x33C08A3E;  // case d'un item Harbor (or)
    private static final int PILL_ON = 0xF013314B;      // bascule active
    private static final int PILL_OFF = 0x3313314B;     // bascule inactive
    private static final int MULTI = 0xFF0A6552;        // pastille « plusieurs variantes »

    /** un filtre de la colonne gauche en mode CRAFTS. */
    private record CraftCat(int accent, String key, byte flag) {}

    private static final CraftCat[] CCATS = {
            new CraftCat(CYAN,   "all",    (byte) 0),
            new CraftCat(YELLOW, "harbor", WikiRecipes.F_HARBOR),
            new CraftCat(ORANGE, "gear",   WikiRecipes.F_GEAR),
            new CraftCat(TEAL,   "blocks", WikiRecipes.F_BLOCK),
            new CraftCat(LILAC,  "food",   WikiRecipes.F_FOOD),
            new CraftCat(GREEN,  "cook",   WikiRecipes.F_COOK),
    };

    /** les deux sections du wiki. */
    private enum Mode { ARTICLES, CRAFTS }

    private static final int ROW_H = 15, ROW_GAP = 3, ROW_STEP = ROW_H + ROW_GAP;
    private static final int BAR_W = 3;      // gouttière de scrollbar (toujours réservée)
    private static final int CELL = 18;      // côté d'une case d'item
    private static final int TOG_H = 12;     // hauteur de la bascule Articles/Crafts

    private int selected;
    private long openedAt;
    private boolean opened;
    private Mode mode = Mode.ARTICLES;

    // ── défilements (px), lissés et bornés ────────────────────────────────
    private float listScroll, listTarget, listMax;
    private float pageScroll, pageTarget, pageMax;

    // ── rectangles de travail, alloués UNE fois puis mutés ────────────────
    private final int[] listRect = new int[4];   // {x,y,w,h} fenêtre du sommaire
    private final int[] pageRect = new int[4];   // {x,y,w,h} fenêtre de l'article
    private final int[] clearRect = new int[4];  // croix d'effacement (w=0 si absente)

    // ── recherche ─────────────────────────────────────────────────────────
    private TextFieldWidget search;
    /** requête normalisée courante ; le filtrage n'est RE-calculé qu'ici. */
    private String query = "";
    /** index des catégories retenues + leur nombre (jamais réalloués). */
    private final int[] filtered = new int[CATS.length];
    private int filteredCount = CATS.length;
    { for (int i = 0; i < CATS.length; i++) filtered[i] = i; }   // état « aucun filtre »
    /** botte de foin normalisée (titre + corps) par catégorie, calculée à init(). */
    private final String[] hay = new String[CATS.length];

    // ── caches i18n (zéro allocation par frame) ───────────────────────────
    private final Text[] tabText = new Text[CATS.length];      // libellé de sommaire
    private final Text[] titleText = new Text[CATS.length];    // titre d'article (bold)
    private final int[] titleW = new int[CATS.length];
    private Text headline, desc, footer, empty, placeholder, glyphClear;
    private Text descFit, footerFit, headFit;
    private int descFitW = -1, footerFitW = -1, headFitW = -1;

    // ── mise en page de l'article, mémoïsée sur (catégorie, largeur) ──────
    /** une ligne prête à dessiner : {@code kind} 0=paragraphe 1=sous-titre 2=astuce. */
    private record Line(byte kind, Text text, int y, int w) {}
    private final List<Line> pageLines = new ArrayList<>();
    private int pageLinesCat = -1, pageLinesW = -1, pageH;

    // ══ NAVIGATEUR DE CRAFTS ══════════════════════════════════════════════
    /** catalogue partagé, construit UNE fois par monde ({@link WikiRecipes}),
     *  et seulement au PREMIER passage en section CRAFTS. */
    private WikiRecipes catalog;
    /** indices (dans {@code catalog.items}) retenus par le filtre courant. */
    private int[] craftFilt = new int[0];
    private int craftCount;
    /** clé du filtre appliqué : {@code requête + '\0' + catégorie}. Tant qu'elle
     *  ne change pas, {@link #applyCraftFilter()} sort en O(1) — appelable par
     *  frame sans coût, et se ré-applique tout seul si le catalogue change. */
    private String craftFiltKey;
    private int craftFiltCat = -1;
    private int craftCat;

    /** défilement de la colonne droite en mode CRAFTS (grille ET fiche). */
    private float gridScroll, gridTarget, gridMax;

    /** objet affiché en fiche ; {@code EMPTY} = on est sur la grille. */
    private ItemStack craftItem = ItemStack.EMPTY;
    /** {@code true} = « utilisé dans », {@code false} = « comment obtenir ». */
    private boolean craftUses;
    private List<WikiRecipes.Shown> craftList = List.of();
    private int craftPage;
    /** pile de navigation : {@code {item, uses, page, scroll}}. La grille elle-même
     *  est une entrée (item vide) — « retour » y revient donc naturellement. */
    private final Deque<Object[]> craftHistory = new ArrayDeque<>();

    // caches i18n de la fiche (invalidés en posant craftName = null)
    private Text craftName, craftSub, craftPageText, craftStation, craftCook;
    private Text craftNameFit;
    private int craftNameFitW = -1;
    private Text craftCountText;
    private int craftCountFor = -1;
    private final Text[] ccatText = new Text[CCATS.length];
    private Text craftsTitle, craftHint, craftNoRecipe, craftNoUses, craftEmptyCat;
    private Text togArticles, togCrafts;
    private int craftsTitleW, togArticlesW, togCraftsW;
    private Text phArticles, phCrafts, glyphBack, glyphPrev, glyphNext, glyphArrow;

    // ── zones cliquables mémorisées au rendu (zéro allocation) ────────────
    private final int[] togRect = new int[4];    // {x,y,demiLargeur,h}
    private final int[] backRect = new int[4];   // w=0 si absent
    private final int[] prevRect = new int[4];
    private final int[] nextRect = new int[4];
    /** géométrie de la grille du dernier rendu : {x, y, colonnes, hauteur vue}. */
    private final int[] gridGeom = new int[4];
    /** cases d'items de la fiche : positions + pile, réutilisées d'une frame
     *  à l'autre (une recette n'excède jamais 9 ingrédients + 1 résultat). */
    private final int[] hotX = new int[16], hotY = new int[16];
    private final ItemStack[] hotStack = new ItemStack[16];
    private int hotCount;

    public WikiScreen(int category) {
        super(Text.translatable("harbor.ui.wiki.title"));
        this.selected = MathHelper.clamp(category, 0, CATS.length - 1);
    }

    /** ouverture DIRECTE sur la section CRAFTS — le « codex » du marin (touche H
     *  et bouton du menu échap) : c'est le même écran, pas un second navigateur. */
    public WikiScreen(boolean crafts) {
        this(0);
        if (crafts) this.mode = Mode.CRAFTS;
    }

    /** ouverture (ou ré-ouverture) sur une catégorie précise — appelée par le
     *  payload serveur {@code /wiki <n>} et par l'onboarding. */
    public void open(int category) {
        this.selected = MathHelper.clamp(category, 0, CATS.length - 1);
        this.pageScroll = this.pageTarget = 0;
        this.pageLinesCat = -1;   // force la reconstruction de la mise en page
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        // caches i18n : reconstruits à chaque init() (ouverture + redimensionnement),
        // ce qui absorbe aussi un changement de langue en cours de partie.
        for (int i = 0; i < CATS.length; i++) {
            String tab = tr("harbor.wiki." + CATS[i].key() + ".tab");
            tabText[i] = t(tab);
            titleText[i] = bold(t(tab.toUpperCase()));
            titleW[i] = textRenderer.getWidth(titleText[i]);
            hay[i] = fold(tab + " " + tr("harbor.wiki." + CATS[i].key() + ".body"));
        }
        headline = bold(t(tr("harbor.ui.wiki.headline")));
        desc = t(tr("harbor.ui.wiki.desc"));
        footer = t(tr("harbor.ui.wiki.footer"));
        empty = t(tr("harbor.ui.wiki.no_result"));
        glyphClear = t("✕");
        glyphBack = t("‹");
        glyphPrev = t("‹");
        glyphNext = t("›");
        glyphArrow = t("➜");
        phArticles = t(tr("harbor.ui.wiki.search")).copy().styled(st -> st.withColor(0xC7DAE6));
        phCrafts = t(tr("harbor.ui.wiki.craft.search")).copy().styled(st -> st.withColor(0xC7DAE6));
        placeholder = mode == Mode.CRAFTS ? phCrafts : phArticles;
        for (int i = 0; i < CCATS.length; i++) ccatText[i] = t(tr("harbor.ui.wiki.craft.cat." + CCATS[i].key()));
        craftsTitle = bold(t(tr("harbor.ui.wiki.craft.tab").toUpperCase()));
        craftsTitleW = textRenderer.getWidth(craftsTitle);
        togArticles = t(tr("harbor.ui.wiki.section.articles"));
        togCrafts = t(tr("harbor.ui.wiki.section.crafts"));
        togArticlesW = textRenderer.getWidth(togArticles);
        togCraftsW = textRenderer.getWidth(togCrafts);
        craftNameFitW = -1;
        craftHint = t(tr("harbor.ui.wiki.craft.hint"));
        craftNoRecipe = t(tr("harbor.ui.wiki.craft.none"));
        craftNoUses = t(tr("harbor.ui.wiki.craft.no_uses"));
        craftEmptyCat = t(tr("harbor.ui.wiki.craft.empty"));
        craftName = null;           // caches de fiche : reconstruits au 1er rendu
        craftCountFor = -1;
        headFitW = descFitW = footerFitW = -1;
        pageLinesCat = -1;

        String previous = search == null ? "" : search.getText();
        search = new TextFieldWidget(textRenderer, 0, 0, 60, 10, Text.literal(""));
        search.setPlaceholder(placeholder);
        search.setDrawsBackground(false);
        search.setMaxLength(32);
        search.setEditableColor(0xF4F9FC);
        search.setText(previous);
        // le filtrage est RE-calculé ici seulement — jamais pendant le rendu.
        search.setChangedListener(s -> applyFilter(s));
        addDrawableChild(search);
        setInitialFocus(search);
        applyFilter(previous);
    }

    // ══ RECHERCHE ═════════════════════════════════════════════════════════

    /** minuscule + sans accents : la comparaison est insensible aux deux. */
    private static String fold(String s) {
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(c);
        }
        return sb.toString().toLowerCase(java.util.Locale.ROOT);
    }

    /** recalcule la liste filtrée. Appelée UNIQUEMENT sur changement de texte. */
    private void applyFilter(String raw) {
        String q = fold(raw == null ? "" : raw.trim());
        query = q;
        craftFiltKey = null;      // le filtre de crafts se ré-applique au prochain rendu
        filteredCount = 0;
        for (int i = 0; i < CATS.length; i++) {
            if (q.isEmpty() || hay[i].contains(q)) filtered[filteredCount++] = i;
        }
        // la sélection est hors filtre → on bascule sur la 1re correspondance
        if (filteredCount > 0 && !isVisible(selected)) select(filtered[0], false);
        listScroll = listTarget = 0;
    }

    private boolean isVisible(int cat) {
        for (int i = 0; i < filteredCount; i++) if (filtered[i] == cat) return true;
        return false;
    }

    private void select(int cat, boolean sound) {
        if (cat == selected) return;
        selected = cat;
        pageScroll = pageTarget = 0;
        pageLinesCat = -1;
        if (sound) sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu (~150 ms, comme LotoScreen)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau wiki.png centré, ratio préservé. RÈGLE PARTAGÉE avec
        // RaftScreen / LotoScreen / KitsScreen (mêmes deux fractions) : tous les
        // panneaux du mod s'affichent à la même taille relative, à toute échelle
        // GUI — et le wordmark, qui dépasse en haut, n'est jamais rogné. ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // zone menthe en coordonnées écran (dérivée des mesures source)
        int cx = dx + (int) (CARD_L * s);
        int cw = (int) ((CARD_R - CARD_L) * s);
        int cTop = dy + (int) (CONTENT_T * s);
        int cBot = dy + (int) (CARD_B * s);
        int pad = Math.max(4, cw / 48);

        int inX = cx + pad, inW = cw - pad * 2;
        int barH = 13;
        int togY = cTop + barH + 3;                 // bascule Articles / Crafts
        int listTop = togY + TOG_H + 4;
        int bottom = cBot - pad;
        int footerY = bottom - 9;
        int listBot = footerY - 4;
        int viewH = Math.max(0, listBot - listTop);

        int colW = MathHelper.clamp((int) (inW * 0.33f), 62, 150);
        int gap = Math.max(6, inW / 40);
        int rX = inX + colW + gap, rW = Math.max(20, inX + inW - rX);
        // gouttière de scrollbar TOUJOURS réservée : la largeur de mise à la
        // ligne ne dépend donc pas de la présence de la barre (pas d'oscillation
        // entre « ça tient » et « ça ne tient plus » d'une frame à l'autre).
        int bodyW = Math.max(20, rW - BAR_W - 4);
        int rowW = Math.max(20, colW - BAR_W - 2);

        listRect[0] = inX;  listRect[1] = listTop;  listRect[2] = colW;  listRect[3] = viewH;
        pageRect[0] = rX;   pageRect[1] = listTop;  pageRect[2] = rW;    pageRect[3] = viewH;

        // ── préparation propre à la section active ────────────────────────
        if (mode == Mode.ARTICLES) {
            // mise en page de l'article : mémoïsée sur (catégorie, largeur)
            if (pageLinesCat != selected || pageLinesW != bodyW) rebuildPage(bodyW);
        } else {
            ensureCatalog();          // O(1) hors changement de monde
            applyCraftFilter();       // O(1) hors changement de requête/catégorie
            ensureCraftText();        // O(1) hors changement de fiche/page
            gridMax = Math.max(0, craftContentH(bodyW) - viewH);
            gridTarget = MathHelper.clamp(gridTarget, 0, gridMax);
            gridScroll = ease(gridScroll, gridTarget);
        }

        // ── bornes + lissage des défilements (indépendants) ──
        int rows = rowCount();
        listMax = Math.max(0, rows * ROW_STEP - ROW_GAP - viewH);
        pageMax = Math.max(0, pageH - viewH);
        listTarget = MathHelper.clamp(listTarget, 0, listMax);
        pageTarget = MathHelper.clamp(pageTarget, 0, pageMax);
        listScroll = ease(listScroll, listTarget);
        pageScroll = ease(pageScroll, pageTarget);

        // ══ PASSE 1 — TEXTURES (plaques) ══════════════════════════════════
        // plaque du sommaire : socle sombre sous l'entrée active
        int selRow = -1;
        for (int i = 0; i < rows; i++) if (rowActive(i)) { selRow = i; break; }
        ctx.enableScissor(inX, listTop, inX + colW, listTop + viewH);
        if (selRow >= 0) {
            int ry = listTop - (int) listScroll + selRow * ROW_STEP;
            ctx.drawTexture(TEX_SHADOW, inX, ry, rowW, ROW_H, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        }
        // flush OBLIGATOIRE : rrect dessine en immédiat (BufferRenderer) alors que
        // drawTexture est mis en lot — sans ce draw() les plaques passeraient
        // PAR-DESSUS les accents et surbrillances tracés juste après.
        ctx.draw();

        // ══ PASSE 2 — FORMES (rrect) ══════════════════════════════════════
        int hoverRow = rowAt(mouseX, mouseY);
        for (int i = 0; i < rows; i++) {
            int ry = listTop - (int) listScroll + i * ROW_STEP;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;
            if (i == hoverRow && !rowActive(i)) HarborShaders.rrect(ctx, inX, ry, rowW, ROW_H, 4, HOVER);
            HarborShaders.rrect(ctx, inX + 3, ry + 3, 3, ROW_H - 6, 1.5f, rowAccent(i));
        }

        // ══ PASSE 3 — TEXTES ══════════════════════════════════════════════
        for (int i = 0; i < rows; i++) {
            int ry = listTop - (int) listScroll + i * ROW_STEP;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;
            ctx.drawText(textRenderer, rowLabel(i), inX + 11, ry + (ROW_H - 8) / 2,
                    rowActive(i) ? PLATE_CREAM : i == hoverRow ? INK : INK_SOFT, false);
        }
        if (rows == 0) {
            HarborLayout.label(ctx, textRenderer, empty, inX, listTop, colW, Math.min(viewH, 40), INK_SOFT);
        }
        ctx.disableScissor();   // disableScissor flush le lot : le texte reste clippé

        // barre de défilement du sommaire (absente si tout tient)
        scrollbar(ctx, inX + colW - BAR_W, listTop, viewH, listScroll, listMax);

        // ══ COLONNE DROITE ════════════════════════════════════════════════
        int accent = mode == Mode.ARTICLES ? CATS[selected].accent() : CCATS[craftCat].accent();
        if (mode == Mode.ARTICLES) {
            ctx.enableScissor(rX, listTop, rX + rW, listTop + viewH);
            int top = listTop - (int) pageScroll;
            // formes d'abord (soulignés d'accent), textes ensuite : jamais entrelacés
            for (Line ln : pageLines) {
                if (ln.kind() != 1) continue;
                int ly = top + ln.y();
                if (ly + 12 < listTop || ly > listTop + viewH) continue;
                HarborShaders.rrect(ctx, rX, ly + 9, ln.w() + 6, 2, 1f, (accent & 0x99FFFFFF));
            }
            for (Line ln : pageLines) {
                int ly = top + ln.y();
                if (ly + 11 < listTop || ly > listTop + viewH) continue;
                switch (ln.kind()) {
                    case 1 -> ctx.drawText(textRenderer, ln.text(), rX, ly, INK, false);
                    case 2 -> ctx.drawText(textRenderer, ln.text(), rX + 4, ly, TIP, false);
                    default -> ctx.drawText(textRenderer, ln.text(), rX, ly, BODY, false);
                }
            }
            ctx.disableScissor();
            scrollbar(ctx, rX + rW - BAR_W, listTop, viewH, pageScroll, pageMax);
        } else {
            renderCrafts(ctx, rX, listTop, rW, bodyW, viewH, mouseX, mouseY);
            scrollbar(ctx, rX + rW - BAR_W, listTop, viewH, gridScroll, gridMax);
        }

        // ══ CHROME ════════════════════════════════════════════════════════
        // — formes : creux de recherche, croix, bascule, en-tête de droite —
        HarborShaders.rrect(ctx, inX, cTop, colW, barH, barH / 2f, FIELD_BG);
        boolean hasQuery = !search.getText().isEmpty();
        if (hasQuery) {
            int cs = barH - 4;
            clearRect[0] = inX + colW - cs - 3; clearRect[1] = cTop + 2;
            clearRect[2] = cs; clearRect[3] = cs;
            boolean chov = HarborLayout.hit(mouseX, mouseY, clearRect[0], clearRect[1], cs, cs);
            HarborShaders.rrect(ctx, clearRect[0], clearRect[1], cs, cs, cs / 2f,
                    chov ? 0xCCB0483A : 0x4413314B);
        } else {
            clearRect[2] = 0;
        }
        search.setX(inX + 7);
        search.setY(cTop + (barH - 8) / 2);
        search.setWidth(colW - 12 - (hasQuery ? barH : 0));

        // bascule ARTICLES | CRAFTS — deux pastilles, la section active en plein
        int halfW = (colW - 3) / 2;
        togRect[0] = inX; togRect[1] = togY; togRect[2] = halfW; togRect[3] = TOG_H;
        HarborShaders.rrect(ctx, inX, togY, halfW, TOG_H, TOG_H / 2f,
                mode == Mode.ARTICLES ? PILL_ON : PILL_OFF);
        HarborShaders.rrect(ctx, inX + halfW + 3, togY, halfW, TOG_H, TOG_H / 2f,
                mode == Mode.CRAFTS ? PILL_ON : PILL_OFF);

        // en-tête de la colonne droite : formes
        backRect[2] = prevRect[2] = nextRect[2] = 0;
        boolean sheet = mode == Mode.CRAFTS && !craftItem.isEmpty();
        if (!sheet) {
            int tw = mode == Mode.ARTICLES ? titleW[selected] : craftsTitleW;
            HarborShaders.rrect(ctx, rX, cTop + barH - 2, Math.min(tw + 6, rW), 2, 1f,
                    (accent & 0xAAFFFFFF));
        } else {
            backRect[0] = rX; backRect[1] = cTop; backRect[2] = 14; backRect[3] = 13;
            HarborShaders.rrect(ctx, rX, cTop, 14, 13, 6f,
                    HarborLayout.hit(mouseX, mouseY, rX, cTop, 14, 13) ? PILL_ON : PILL_OFF);
            if (craftList.size() > 1) {
                int pw = textRenderer.getWidth(craftPageText);
                int nx = rX + rW - 11, px = nx - pw - 14;
                prevRect[0] = px; prevRect[1] = cTop + 16; prevRect[2] = 10; prevRect[3] = 10;
                nextRect[0] = nx; nextRect[1] = cTop + 16; nextRect[2] = 10; nextRect[3] = 10;
                HarborShaders.rrect(ctx, px, cTop + 16, 10, 10, 5f,
                        HarborLayout.hit(mouseX, mouseY, px, cTop + 16, 10, 10) ? PILL_ON : PILL_OFF);
                HarborShaders.rrect(ctx, nx, cTop + 16, 10, 10, 5f,
                        HarborLayout.hit(mouseX, mouseY, nx, cTop + 16, 10, 10) ? PILL_ON : PILL_OFF);
            }
        }

        // — items du chrome : l'icône de la fiche, entre deux flushs —
        // (jamais au-dessus de cTop : la bande du wordmark, re-blittée en fin de
        // frame, recouvre TOUT ce qui dépasse cette ligne.)
        ctx.draw();
        if (sheet) ctx.drawItem(craftItem, rX + 18, cTop);
        ctx.draw();

        // — textes du chrome —
        ctx.drawText(textRenderer, togArticles, inX + (halfW - togArticlesW) / 2, togY + 2,
                mode == Mode.ARTICLES ? PLATE_CREAM : INK_SOFT, false);
        ctx.drawText(textRenderer, togCrafts, inX + halfW + 3 + (halfW - togCraftsW) / 2, togY + 2,
                mode == Mode.CRAFTS ? PLATE_CREAM : INK_SOFT, false);

        if (mode == Mode.ARTICLES) {
            ctx.drawText(textRenderer, titleText[selected], rX, cTop + 2, INK, false);
        } else if (!sheet) {
            ctx.drawText(textRenderer, craftsTitle, rX, cTop + 2, INK, false);
            if (craftCountText != null) {
                ctx.drawText(textRenderer, craftCountText, rX, cTop + 17, INK_FAINT, false);
            }
        } else {
            HarborLayout.label(ctx, textRenderer, glyphBack, rX, cTop, 14, 13, PLATE_CREAM);
            int nameW = Math.max(0, rW - 40);
            if (craftNameFitW != nameW) { craftNameFitW = nameW; craftNameFit = clipText(craftName, nameW); }
            ctx.drawText(textRenderer, craftNameFit, rX + 38, cTop + 3, INK, false);
            ctx.drawText(textRenderer, craftSub, rX, cTop + 17, INK_SOFT, false);
            if (prevRect[2] > 0) {
                HarborLayout.label(ctx, textRenderer, glyphPrev, prevRect[0], prevRect[1], 10, 10, PLATE_CREAM);
                HarborLayout.label(ctx, textRenderer, glyphNext, nextRect[0], nextRect[1], 10, 10, PLATE_CREAM);
                ctx.drawText(textRenderer, craftPageText, prevRect[0] + 12, cTop + 17, INK_SOFT, false);
            }
        }

        // pied : rappel des commandes + baseline du guide, sur une seule ligne
        Text foot = mode == Mode.CRAFTS ? craftHint : footer;
        if (footerFitW != inW) { footerFitW = inW; footerFit = clipText(foot, inW * 3 / 5); }
        ctx.drawText(textRenderer, footerFit, inX, footerY, INK_FAINT, false);
        int dw2 = inW - textRenderer.getWidth(footerFit) - 8;
        if (descFitW != dw2) { descFitW = dw2; descFit = clipText(desc, Math.max(0, dw2)); }
        if (dw2 > 12) {
            ctx.drawText(textRenderer, descFit,
                    inX + inW - textRenderer.getWidth(descFit), footerY, INK_FAINT, false);
        }

        super.render(ctx, mouseX, mouseY, delta);

        // croix d'effacement : glyphe par-dessus sa pastille
        if (clearRect[2] > 0) {
            HarborLayout.label(ctx, textRenderer, glyphClear,
                    clearRect[0], clearRect[1], clearRect[2], clearRect[3], PLATE_CREAM);
        }

        // ── wordmark « WIKI » : la bande haute du PNG re-blittée EN DERNIER,
        // par-dessus tout le contenu. Le logo ne peut plus jamais être recouvert.
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, (int) (CONTENT_T * s),
                0, 0, IMG_W, (int) CONTENT_T, IMG_W, IMG_H);

        // titre display : APRÈS la bande (sinon elle le recouvrirait), dans la
        // portion gauche où le wordmark ne descend PAS (x 356..1106 : descente
        // max mesurée 518, alors que la ligne de base du titre est à ≥ 546 en
        // pixels source quelle que soit l'échelle). La bande vient de repeindre
        // de la menthe vierge à cet endroit : le titre s'y pose proprement.
        int headW = (int) ((HEAD_FREE_R - CARD_L) * s) - pad;
        if (headFitW != headW) { headFitW = headW; headFit = clipText(headline, headW); }
        ctx.drawText(textRenderer, headFit, inX, cTop - 11, INK, false);

        // ── infobulle vanilla : TOUT DERNIER, après le wordmark. Elle translate
        // z de +400 : rien ne peut passer devant. Les zones de survol viennent du
        // rendu qui précède (grille : arithmétique ; fiche : tableau réutilisé).
        if (mode == Mode.CRAFTS) {
            ItemStack tip = hoveredCraft(mouseX, mouseY);
            if (!tip.isEmpty()) HarborTooltip.render(ctx, mouseX, mouseY, tip);
        }
    }

    // ══ NAVIGATEUR DE CRAFTS — RENDU ══════════════════════════════════════

    /**
     * Colonne droite en section CRAFTS : la grille d'objets, ou la fiche recette.
     * Tout est clippé au scissor de la fenêtre ; les passes sont strictement
     * séparées <b>formes → {@code draw()} → items → {@code draw()} → textes</b>.
     */
    private void renderCrafts(DrawContext ctx, int rX, int top, int rW, int bodyW,
                              int viewH, int mx, int my) {
        hotCount = 0;
        gridGeom[2] = 0;
        if (viewH <= 0 || catalog == null) return;
        ctx.enableScissor(rX, top, rX + rW, top + viewH);
        if (craftItem.isEmpty()) renderGrid(ctx, rX, top, bodyW, viewH, mx, my);
        else renderSheet(ctx, rX, top, bodyW, viewH, mx, my);
        ctx.disableScissor();
    }

    private void renderGrid(DrawContext ctx, int gx, int gy, int bodyW, int viewH, int mx, int my) {
        int cols = Math.max(1, bodyW / CELL);
        gridGeom[0] = gx; gridGeom[1] = gy; gridGeom[2] = cols; gridGeom[3] = viewH;
        if (craftCount == 0) {
            HarborLayout.label(ctx, textRenderer, craftEmptyCat, gx, gy, bodyW,
                    Math.min(viewH, 40), INK_SOFT);
            return;
        }
        int sc = (int) gridScroll;
        // fenêtre visible DÉDUITE du défilement : la grille n'est jamais
        // reconstruite, on ne parcourt que les quelques lignes à l'écran.
        int first = Math.max(0, sc / CELL * cols);
        int last = Math.min(craftCount, first + cols * (viewH / CELL + 2));
        int hover = gridIndexAt(mx, my);

        // PASSE 1 — formes
        for (int i = first; i < last; i++) {
            int ix = gx + (i % cols) * CELL, iy = gy + (i / cols) * CELL - sc;
            if (i == hover) HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HOVER);
            else if ((catalog.flags[craftFilt[i]] & WikiRecipes.F_HARBOR) != 0)
                HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HARBOR);
        }
        ctx.draw();
        // PASSE 2 — items
        for (int i = first; i < last; i++) {
            int ix = gx + (i % cols) * CELL, iy = gy + (i / cols) * CELL - sc;
            ctx.drawItem(catalog.items.get(craftFilt[i]), ix + 1, iy + 1);
        }
        ctx.draw();
        // (pas de passe texte dans la grille)
    }

    private void renderSheet(DrawContext ctx, int rX, int top, int bodyW, int viewH, int mx, int my) {
        int oy = top + 2 - (int) gridScroll;
        if (craftList.isEmpty()) {
            ctx.drawText(textRenderer, craftUses ? craftNoUses : craftNoRecipe,
                    rX, oy + 6, INK_SOFT, false);
            return;
        }
        WikiRecipes.Shown sh = craftList.get(MathHelper.clamp(craftPage, 0, craftList.size() - 1));
        int cols = sh.cols(), n = cols * sh.rows();
        int gw = cols * CELL, gh = sh.rows() * CELL;
        int totalW = gw + 14 + CELL;
        int ox = rX + Math.max(0, (bodyW - totalW) / 2);
        int gy = oy + 12;
        int resX = ox + gw + 14, resY = gy + (gh - CELL) / 2;

        // PASSE 1 — formes : toutes les cases, puis les pastilles « variantes »
        for (int i = 0; i < n; i++) {
            slotShape(ctx, ox + (i % cols) * CELL, gy + (i / cols) * CELL, mx, my);
        }
        slotShape(ctx, resX, resY, mx, my);
        for (int i = 0; i < n; i++) {
            if (sh.cells()[i].length <= 1) continue;
            HarborShaders.rrect(ctx, ox + (i % cols) * CELL + CELL - 5,
                    gy + (i / cols) * CELL + 2, 3, 3, 1.5f, MULTI);
        }
        ctx.draw();

        // PASSE 2 — items (et enregistrement des zones de clic/survol)
        long slot = Util.getMeasuringTimeMs() / 1000L;   // ~1 s par variante, comme JEI
        for (int i = 0; i < n; i++) {
            ItemStack[] cell = sh.cells()[i];
            if (cell.length == 0) continue;
            putItem(ctx, cell[(int) (slot % cell.length)],
                    ox + (i % cols) * CELL, gy + (i / cols) * CELL);
        }
        putItem(ctx, sh.result(), resX, resY);
        ctx.draw();

        // PASSE 3 — textes
        ctx.drawText(textRenderer, craftStation, rX, oy, TIP, false);
        ctx.drawText(textRenderer, glyphArrow, ox + gw + 2, resY + 5, INK, false);
        if (craftCook != null) {
            ctx.drawText(textRenderer, craftCook, rX, gy + Math.max(gh, CELL) + 5, INK_SOFT, false);
        }
    }

    /** hauteur du contenu de la colonne droite en CRAFTS — sert aux bornes. */
    private int craftContentH(int bodyW) {
        if (catalog == null) return 0;
        if (craftItem.isEmpty()) {
            int cols = Math.max(1, bodyW / CELL);
            return (craftCount + cols - 1) / cols * CELL + 2;
        }
        if (craftList.isEmpty()) return 24;
        WikiRecipes.Shown sh = craftList.get(MathHelper.clamp(craftPage, 0, craftList.size() - 1));
        return 14 + Math.max(sh.rows() * CELL, CELL) + (sh.time() > 0 ? 14 : 0) + 6;
    }

    private void slotShape(DrawContext ctx, int sx, int sy, int mx, int my) {
        boolean hov = mx >= sx && mx < sx + CELL && my >= sy && my < sy + CELL;
        HarborShaders.rrect(ctx, sx, sy, CELL, CELL, 4, hov ? CELL_HOVER : SLOT_DEEP);
        HarborShaders.outline(ctx, sx, sy, CELL, CELL, 4, 1f, SLOT_EDGE);
    }

    private void putItem(DrawContext ctx, ItemStack s, int sx, int sy) {
        if (s == null || s.isEmpty()) return;
        ctx.drawItem(s, sx + 1, sy + 1);
        if (s.getCount() > 1) ctx.drawItemInSlot(textRenderer, s, sx + 1, sy + 1);
        if (hotCount < hotX.length) {
            hotX[hotCount] = sx; hotY[hotCount] = sy; hotStack[hotCount] = s; hotCount++;
        }
    }

    // ══ NAVIGATEUR DE CRAFTS — ÉTAT ═══════════════════════════════════════

    /** rattache l'écran au catalogue du monde courant (construction paresseuse). */
    private void ensureCatalog() {
        WikiRecipes c = WikiRecipes.get();
        if (c == catalog) return;
        catalog = c;
        craftFilt = new int[c.items.size()];
        craftFiltKey = null;
        craftHistory.clear();
        craftItem = ItemStack.EMPTY;
        craftList = List.of();
    }

    /**
     * Recalcule la liste filtrée d'objets. Gardée par une clé
     * {@code requête + catégorie} : appelée à chaque frame, elle ne fait le
     * travail QUE si l'un des deux a changé.
     */
    private void applyCraftFilter() {
        // comparaison SANS allocation : la requête est déjà une chaîne stable
        // (une seule par frappe) et la catégorie un int.
        if (query.equals(craftFiltKey) && craftCat == craftFiltCat) return;
        craftFiltKey = query;
        craftFiltCat = craftCat;
        byte flag = CCATS[craftCat].flag();
        craftCount = 0;
        for (int i = 0; i < catalog.folded.length; i++) {
            if (flag != 0 && (catalog.flags[i] & flag) == 0) continue;
            if (!query.isEmpty() && !catalog.folded[i].contains(query)) continue;
            craftFilt[craftCount++] = i;
        }
        gridScroll = gridTarget = 0;
        craftCountFor = -1;
    }

    /** caches i18n de la fiche : reconstruits seulement quand elle change. */
    private void ensureCraftText() {
        if (craftCountFor != craftCount) {
            craftCountFor = craftCount;
            craftCountText = t(tr("harbor.ui.wiki.craft.count", craftCount));
        }
        if (craftName != null || craftItem.isEmpty()) return;
        craftName = bold(t(craftItem.getName().getString()));
        craftNameFitW = -1;
        craftSub = t(tr(craftUses ? "harbor.ui.wiki.craft.uses" : "harbor.ui.wiki.craft.how"));
        craftPageText = craftList.size() > 1
                ? t((craftPage + 1) + " / " + craftList.size()) : t("");
        if (craftList.isEmpty()) { craftStation = empty; craftCook = null; return; }
        WikiRecipes.Shown sh = craftList.get(MathHelper.clamp(craftPage, 0, craftList.size() - 1));
        craftStation = bold(t(tr(sh.kind().key)));
        craftCook = sh.time() > 0
                ? t(tr("harbor.ui.wiki.craft.cook", String.format(java.util.Locale.ROOT, "%.1f", sh.time() / 20f),
                       String.format(java.util.Locale.ROOT, "%.1f", sh.xp())))
                : null;
    }

    /** ouvre la fiche d'un objet en empilant l'état courant (retour possible). */
    private void openCraft(ItemStack stack, boolean uses) {
        if (catalog == null || stack == null || stack.isEmpty()) return;
        craftHistory.push(new Object[]{craftItem, craftUses, craftPage, gridTarget});
        craftItem = stack.copyWithCount(1);
        craftUses = uses;
        craftPage = 0;
        craftList = uses ? catalog.usesOf(craftItem.getItem()) : catalog.recipesFor(craftItem.getItem());
        gridScroll = gridTarget = 0;
        craftName = null;
        sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
    }

    /** dépile un cran d'historique. La grille est elle-même une entrée. */
    private boolean craftBack() {
        if (craftHistory.isEmpty()) return false;
        Object[] st = craftHistory.pop();
        craftItem = (ItemStack) st[0];
        craftUses = (Boolean) st[1];
        craftPage = (Integer) st[2];
        craftList = craftItem.isEmpty() ? List.of()
                : craftUses ? catalog.usesOf(craftItem.getItem())
                            : catalog.recipesFor(craftItem.getItem());
        gridScroll = gridTarget = (Float) st[3];
        craftName = null;
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
        return true;
    }

    private void setPage(int page) {
        if (craftList.size() < 2) return;
        int p = Math.floorMod(page, craftList.size());
        if (p == craftPage) return;
        craftPage = p;
        craftName = null;                 // invalide station / cuisson / « n / m »
        gridScroll = gridTarget = 0;
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
    }

    private void setMode(Mode m) {
        if (mode == m) return;
        mode = m;
        listScroll = listTarget = 0;
        footerFitW = -1;                  // le pied change de texte selon la section
        if (m == Mode.CRAFTS) ensureCatalog();
        if (search != null) search.setPlaceholder(m == Mode.CRAFTS ? phCrafts : phArticles);
        sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.05f);
    }

    // ── survol : arithmétique pour la grille, tableau réutilisé pour la fiche ──

    private int gridIndexAt(double mx, double my) {
        int cols = gridGeom[2];
        if (cols <= 0) return -1;
        int gx = gridGeom[0], gy = gridGeom[1], viewH = gridGeom[3];
        if (mx < gx || mx >= gx + cols * CELL || my < gy || my >= gy + viewH) return -1;
        int col = (int) ((mx - gx) / CELL);
        int row = (int) ((my - gy + (int) gridScroll) / CELL);
        int idx = row * cols + col;
        return (idx < 0 || idx >= craftCount) ? -1 : idx;
    }

    /** pile survolée dans la colonne droite, ou {@code EMPTY}. */
    private ItemStack hoveredCraft(double mx, double my) {
        if (catalog == null) return ItemStack.EMPTY;
        // borné à la fenêtre de la colonne : une case à moitié clippée ne
        // déclenche pas d'infobulle en dehors du cadre menthe.
        if (!HarborLayout.hit(mx, my, pageRect[0], pageRect[1], pageRect[2], pageRect[3]))
            return ItemStack.EMPTY;
        if (craftItem.isEmpty()) {
            int i = gridIndexAt(mx, my);
            return i < 0 ? ItemStack.EMPTY : catalog.items.get(craftFilt[i]);
        }
        for (int i = 0; i < hotCount; i++) {
            if (mx >= hotX[i] && mx < hotX[i] + CELL && my >= hotY[i] && my < hotY[i] + CELL)
                return hotStack[i];
        }
        return ItemStack.EMPTY;
    }

    // ── accès génériques à la colonne gauche (articles OU filtres de crafts) ──

    private int rowCount() { return mode == Mode.ARTICLES ? filteredCount : CCATS.length; }
    private Text rowLabel(int i) { return mode == Mode.ARTICLES ? tabText[filtered[i]] : ccatText[i]; }
    private int rowAccent(int i) { return mode == Mode.ARTICLES ? CATS[filtered[i]].accent() : CCATS[i].accent(); }
    private boolean rowActive(int i) { return mode == Mode.ARTICLES ? filtered[i] == selected : i == craftCat; }

    private static float ease(float cur, float target) {
        cur += (target - cur) * 0.35f;
        return Math.abs(target - cur) < 0.5f ? target : cur;
    }

    /** barre de défilement fine — rien n'est dessiné si tout tient. */
    private void scrollbar(DrawContext ctx, int x, int y, int viewH, float scroll, float max) {
        if (max <= 0 || viewH <= 0) return;
        float frac = viewH / (viewH + max);
        float thumbH = Math.max(10, viewH * frac);
        float pos = scroll / max;
        HarborShaders.rrect(ctx, x, y, BAR_W, viewH, BAR_W / 2f, TRACK);
        HarborShaders.rrect(ctx, x, y + (viewH - thumbH) * pos, BAR_W, thumbH, BAR_W / 2f, THUMB);
    }

    /** index de LIGNE du sommaire sous le curseur, -1 hors fenêtre. */
    private int rowAt(double mx, double my) {
        if (!HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) return -1;
        int idx = (int) ((my - listRect[1] + listScroll) / ROW_STEP);
        if (idx < 0 || idx >= rowCount()) return -1;
        // la gouttière entre deux lignes ne sélectionne rien
        double local = (my - listRect[1] + listScroll) - (double) idx * ROW_STEP;
        return local > ROW_H ? -1 : idx;
    }

    // ══ MISE EN PAGE DE L'ARTICLE ═════════════════════════════════════════

    /**
     * Construit la liste des lignes prêtes à dessiner pour la catégorie active,
     * à la largeur {@code w}. Appelée UNIQUEMENT quand (catégorie, largeur)
     * change — jamais pendant une frame stable. Les {@link Text} sont créés ici
     * une fois pour toutes : le rendu n'alloue plus rien.
     */
    private void rebuildPage(int w) {
        pageLines.clear();
        int cy = 0;
        String body = tr("harbor.wiki." + CATS[selected].key() + ".body");
        for (String raw : body.split("\n")) {
            String line = raw.strip();
            if (line.isEmpty()) { cy += 6; continue; }

            if (line.startsWith("# ")) {                        // sous-titre
                cy += 4;
                Text tx = bold(t(line.substring(2)));
                pageLines.add(new Line((byte) 1, tx, cy, textRenderer.getWidth(tx)));
                cy += 15;
            } else if (line.startsWith("> ")) {                 // astuce
                for (String ln : wrapLines("◆ " + line.substring(2), w - 8)) {
                    pageLines.add(new Line((byte) 2, t(ln), cy, 0));
                    cy += 11;
                }
                cy += 2;
            } else {                                            // paragraphe
                for (String ln : wrapLines(line, w)) {
                    pageLines.add(new Line((byte) 0, t(ln), cy, 0));
                    cy += 11;
                }
                cy += 2;
            }
        }
        pageH = cy + 4;
        pageLinesCat = selected;
        pageLinesW = w;
    }

    /**
     * PERF : la mise à la ligne était recalculée à CHAQUE frame, et en O(mots²) —
     * pour chaque mot ajouté, on remesurait le paragraphe entier depuis le début
     * ({@code getWidth(cur + " " + word)}). Sur une page de wiki de quelques
     * centaines de mots ça fait des dizaines de milliers de mesures de texte par
     * image, pour un contenu strictement STATIQUE (i18n figé) qui ne change ni au
     * défilement ni au survol.
     * <p>Le découpage est mémoïsé sur <b>(largeur, paragraphe)</b> : calculé une
     * fois à l'ouverture d'une catégorie, réutilisé ensuite. La largeur fait
     * partie de la clé, donc un changement de largeur de colonne (redimension-
     * nement, autre échelle GUI) produit ses propres entrées sans invalidation.
     * Le changement de langue produit d'autres chaînes, donc d'autres clés — rien
     * à invalider non plus. Le cache est borné par le volume de texte du wiki
     * (statique).</p>
     * <p>Depuis la refonte, cette mémoïsation est en plus <b>doublée</b> par
     * {@link #rebuildPage} : elle n'est ré-interrogée que lorsque la catégorie ou
     * la largeur de colonne change, jamais par frame.</p>
     */
    private static final java.util.Map<String, java.util.List<String>> WRAP_CACHE =
            new java.util.HashMap<>();

    private java.util.List<String> wrapLines(String text, int w) {
        String key = w + " " + text;
        java.util.List<String> hit = WRAP_CACHE.get(key);
        if (hit != null) return hit;
        java.util.List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            String test = cur.length() == 0 ? word : cur + " " + word;
            if (textRenderer.getWidth(t(test)) > w && cur.length() > 0) {
                out.add(cur.toString());
                cur = new StringBuilder(word);
            } else {
                cur = new StringBuilder(test);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        WRAP_CACHE.put(key, out);
        return out;
    }

    // ══ INTERACTIONS ══════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // croix d'effacement de la recherche
        if (clearRect[2] > 0
                && HarborLayout.hit(mx, my, clearRect[0], clearRect[1], clearRect[2], clearRect[3])) {
            search.setText("");
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
            return true;
        }
        // bascule ARTICLES | CRAFTS
        if (togRect[2] > 0 && HarborLayout.hit(mx, my, togRect[0], togRect[1], togRect[2], togRect[3])) {
            setMode(Mode.ARTICLES);
            return true;
        }
        if (togRect[2] > 0 && HarborLayout.hit(mx, my, togRect[0] + togRect[2] + 3, togRect[1],
                togRect[2], togRect[3])) {
            setMode(Mode.CRAFTS);
            return true;
        }
        int row = rowAt(mx, my);
        if (row >= 0) {
            if (mode == Mode.ARTICLES) select(filtered[row], true);
            else if (row != craftCat) {
                craftCat = row;
                craftFiltKey = null;
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            }
            return true;
        }
        if (mode == Mode.CRAFTS) {
            // retour d'un cran d'historique
            if (backRect[2] > 0 && HarborLayout.hit(mx, my, backRect[0], backRect[1], backRect[2], backRect[3])) {
                craftBack();
                return true;
            }
            // pagination « n / m »
            if (prevRect[2] > 0) {
                if (HarborLayout.hit(mx, my, prevRect[0], prevRect[1], prevRect[2], prevRect[3])) {
                    setPage(craftPage - 1);
                    return true;
                }
                if (HarborLayout.hit(mx, my, nextRect[0], nextRect[1], nextRect[2], nextRect[3])) {
                    setPage(craftPage + 1);
                    return true;
                }
            }
            // clic gauche = « recettes de », clic droit = « utilisé dans »
            ItemStack hit = hoveredCraft(mx, my);
            if (!hit.isEmpty()) {
                openCraft(hit, button == 1);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    /** molette : chaque colonne défile indépendamment, selon le survol. */
    @Override
    public boolean mouseScrolled(double mx, double my, double hAmount, double vAmount) {
        if (HarborLayout.hit(mx, my, listRect[0], listRect[1], listRect[2], listRect[3])) {
            listTarget = MathHelper.clamp(listTarget - (float) vAmount * ROW_STEP, 0, listMax);
            return true;
        }
        if (HarborLayout.hit(mx, my, pageRect[0], pageRect[1], pageRect[2], pageRect[3])) {
            if (mode == Mode.CRAFTS) {
                gridTarget = MathHelper.clamp(gridTarget - (float) vAmount * CELL * 1.5f, 0, gridMax);
            } else {
                pageTarget = MathHelper.clamp(pageTarget - (float) vAmount * 24f, 0, pageMax);
            }
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean emptySearch = search == null || search.getText().isEmpty();
        // Échap : vide d'abord la recherche, puis remonte l'historique de crafts,
        // et seulement ensuite ferme l'écran.
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            if (!emptySearch) {
                search.setText("");
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
                return true;
            }
            if (mode == Mode.CRAFTS && craftBack()) return true;
        }
        // Retour arrière hors saisie = un cran d'historique (comme JEI)
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE && emptySearch
                && mode == Mode.CRAFTS && craftBack()) {
            return true;
        }
        // ← / → paginent les recettes multiples — SEULEMENT hors saisie, sinon
        // elles voleraient le déplacement du curseur dans la barre de recherche.
        if (mode == Mode.CRAFTS && (search == null || !search.isFocused())
                && !craftItem.isEmpty() && craftList.size() > 1) {
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT) { setPage(craftPage - 1); return true; }
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT) { setPage(craftPage + 1); return true; }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ── utilitaires ───────────────────────────────────────────────────────

    /** tronque un libellé à {@code maxW} px avec « … ». Ne réalloue QUE si le
     *  texte déborde réellement (appelé sur changement de largeur, pas par frame). */
    private Text clipText(Text src, int maxW) {
        if (maxW <= 0) return Text.literal("").setStyle(src.getStyle());
        if (textRenderer.getWidth(src) <= maxW) return src;
        StringBuilder sb = new StringBuilder(src.getString());
        Text probe;
        while (sb.length() > 1) {
            probe = Text.literal(sb + "…").setStyle(src.getStyle());
            if (textRenderer.getWidth(probe) <= maxW) break;
            sb.setLength(sb.length() - 1);
        }
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
