package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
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
    };

    private static final int ROW_H = 15, ROW_GAP = 3, ROW_STEP = ROW_H + ROW_GAP;
    private static final int BAR_W = 3;      // gouttière de scrollbar (toujours réservée)

    private int selected;
    private long openedAt;
    private boolean opened;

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

    public WikiScreen(int category) {
        super(Text.translatable("harbor.ui.wiki.title"));
        this.selected = MathHelper.clamp(category, 0, CATS.length - 1);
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
        placeholder = t(tr("harbor.ui.wiki.search")).copy().styled(st -> st.withColor(0xC7DAE6));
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
        int listTop = cTop + barH + 4;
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

        // ── mise en page de l'article : mémoïsée sur (catégorie, largeur) ──
        if (pageLinesCat != selected || pageLinesW != bodyW) rebuildPage(bodyW);

        // ── bornes + lissage des deux défilements (indépendants) ──
        listMax = Math.max(0, filteredCount * ROW_STEP - ROW_GAP - viewH);
        pageMax = Math.max(0, pageH - viewH);
        listTarget = MathHelper.clamp(listTarget, 0, listMax);
        pageTarget = MathHelper.clamp(pageTarget, 0, pageMax);
        listScroll = ease(listScroll, listTarget);
        pageScroll = ease(pageScroll, pageTarget);

        // ══ PASSE 1 — TEXTURES (plaques) ══════════════════════════════════
        // plaque du sommaire : socle sombre sous l'entrée active
        int selRow = -1;
        for (int i = 0; i < filteredCount; i++) if (filtered[i] == selected) selRow = i;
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
        for (int i = 0; i < filteredCount; i++) {
            int c = filtered[i];
            int ry = listTop - (int) listScroll + i * ROW_STEP;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;
            if (i == hoverRow && c != selected) HarborShaders.rrect(ctx, inX, ry, rowW, ROW_H, 4, HOVER);
            HarborShaders.rrect(ctx, inX + 3, ry + 3, 3, ROW_H - 6, 1.5f, CATS[c].accent());
        }

        // ══ PASSE 3 — TEXTES ══════════════════════════════════════════════
        for (int i = 0; i < filteredCount; i++) {
            int c = filtered[i];
            int ry = listTop - (int) listScroll + i * ROW_STEP;
            if (ry + ROW_H < listTop || ry > listTop + viewH) continue;
            ctx.drawText(textRenderer, tabText[c], inX + 11, ry + (ROW_H - 8) / 2,
                    c == selected ? PLATE_CREAM : i == hoverRow ? INK : INK_SOFT, false);
        }
        if (filteredCount == 0) {
            HarborLayout.label(ctx, textRenderer, empty, inX, listTop, colW, Math.min(viewH, 40), INK_SOFT);
        }
        ctx.disableScissor();   // disableScissor flush le lot : le texte reste clippé

        // barre de défilement du sommaire (absente si tout tient)
        scrollbar(ctx, inX + colW - BAR_W, listTop, viewH, listScroll, listMax);

        // ══ COLONNE DROITE — l'article ════════════════════════════════════
        ctx.enableScissor(rX, listTop, rX + rW, listTop + viewH);
        int top = listTop - (int) pageScroll;
        // formes d'abord (soulignés d'accent), textes ensuite : jamais entrelacés
        int accent = CATS[selected].accent();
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

        // ══ CHROME : recherche, titre d'article, titre display, pied ══════
        // creux de la barre de recherche + croix d'effacement (formes)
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

        // titre de l'article actif, aligné sur la barre de recherche
        ctx.drawText(textRenderer, titleText[selected], rX, cTop + 2, INK, false);
        HarborShaders.rrect(ctx, rX, cTop + barH - 2, Math.min(titleW[selected] + 6, rW), 2, 1f,
                (accent & 0xAAFFFFFF));

        // pied : rappel des commandes + baseline du guide, sur une seule ligne
        if (footerFitW != inW) { footerFitW = inW; footerFit = clipText(footer, inW * 3 / 5); }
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
    }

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
        if (idx < 0 || idx >= filteredCount) return -1;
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
        int row = rowAt(mx, my);
        if (row >= 0) {
            select(filtered[row], true);
            return true;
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
            pageTarget = MathHelper.clamp(pageTarget - (float) vAmount * 24f, 0, pageMax);
            return true;
        }
        return super.mouseScrolled(mx, my, hAmount, vAmount);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Échap vide d'abord la recherche (effacement rapide), puis ferme l'écran
        if (keyCode == 256 && search != null && !search.getText().isEmpty()) {
            search.setText("");
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
            return true;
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
