package gg.echelon.harbor.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/**
 * SKELETON DE LAYOUT partagé du kit Harbor — une SEULE source de vérité pour
 * l'alignement de TOUS les écrans. Fini les offsets magiques (+2, y+5, x=210…) :
 * on mesure le texte et on le centre dans sa boîte.
 *
 * <p>100 % statique, ZÉRO allocation par frame (sauf le petit {@link Stack} que
 * les écrans mettent en CACHE dans un champ et {@code reset()} chaque frame).
 * S'appuie sur {@link HarborShaders} (formes SDF) et la palette {@link HarborUi}.
 * Respecte les passes séparées formes → items → texte : ces helpers ne dessinent
 * QUE ce qu'on leur demande (une forme OU un texte), jamais les deux entrelacés
 * — sauf {@link #button}/{@link #checkbox} qui sont des primitives « atomiques »
 * dessinées dans la passe formes d'un écran (le texte du bouton suit sa forme).
 */
public final class HarborLayout {

    private HarborLayout() {}

    // ── MÉTRIQUES STANDARD (une seule source pour tout le mod) ──────────────
    /** marge de contenu intérieure d'un panneau/dossier. */
    public static final int PAD = 24;
    /** hauteur d'une ligne de texte (fontHeight vanilla = 9). */
    public static final int TEXT_H = 9;
    /** hauteur d'une ligne de liste. */
    public static final int ROW_H = 30;
    /** hauteur standard d'un bouton pilule. */
    public static final int BTN_H = 22;
    /** gouttière standard entre deux éléments. */
    public static final int GAP = 8;
    /** rayon d'arrondi standard (cartes/panneaux). */
    public static final int RADIUS = 10;
    /** taille standard d'une case à cocher. */
    public static final int BOX = 11;
    /** décalage du TITRE display sous le haut du corps de dossier. */
    public static final int TITLE_DY = 8;
    /** hauteur réservée au bloc titre (la fonte harbor:title est HAUTE : en
     *  dessous de ~40 px le contenu vient toucher les jambages). */
    public static final int TITLE_BLOCK = 40;

    /** Y du TITRE display dans un corps de dossier commençant en {@code bodyY}. */
    public static int titleY(int bodyY) { return bodyY + TITLE_DY; }

    /** Y du PREMIER élément de contenu sous le titre. Une seule source : évite les
     *  gaps de 16/20/24 px bricolés écran par écran. */
    public static int contentY(int bodyY) { return bodyY + TITLE_BLOCK; }

    // ── PALETTE partagée (re-export pour que les écrans tapent une seule source) ──
    public static final int NAVY = 0xFF0D181E;
    public static final int GREEN = 0xFF5AE68C;         // vert online / accent principal
    public static final int CREAM = HarborUi.CREAM;
    public static final int INK = HarborUi.INK;
    public static final int GOLD = 0xFFF2B33D;
    public static final int TEAL = 0xFF2AA88C;
    public static final int SUBTLE = 0x88A8D4EE;        // texte secondaire sur navy
    public static final int PALE = HarborUi.CYAN_PALE;  // texte tertiaire sur navy
    // Voiles internes NEUTRES (noir translucide), volontairement sans teinte :
    // ils creusent par rapport au corps quelle que soit l'encre du dossier.
    // Un voile teinté ne marcherait que sur les dossiers teal, et un voile
    // blanc laverait les dossiers clairs (or, orange). L'ancien 0x0F2168 était
    // un indigo qui n'appartenait à aucune charte.
    public static final int PANEL_BG = 0x40000000;      // fond de carte interne
    public static final int SLOT_BG = 0x26000000;       // fond de ligne/slot

    // ── TEXTE ───────────────────────────────────────────────────────────────

    /** texte CENTRÉ horizontalement + verticalement dans la boîte (x,y,w,h).
     *  C'est LA cause n°1 du « texte de travers » : ici on mesure et on centre. */
    public static void label(DrawContext ctx, TextRenderer tr, Text t,
                             int x, int y, int w, int h, int color) {
        ctx.drawText(tr, t, x + (w - tr.getWidth(t)) / 2, y + (h - TEXT_H) / 2 + 1, color, false);
    }

    public static void label(DrawContext ctx, TextRenderer tr, String s,
                             int x, int y, int w, int h, int color) {
        label(ctx, tr, HarborUi.t(s), x, y, w, h, color);
    }

    /** texte aligné à GAUCHE, centré verticalement dans une hauteur de ligne h.
     *  x = bord gauche du texte (padding déjà appliqué par l'appelant). */
    public static void left(DrawContext ctx, TextRenderer tr, Text t,
                            int x, int y, int h, int color) {
        ctx.drawText(tr, t, x, y + (h - TEXT_H) / 2 + 1, color, false);
    }

    public static void left(DrawContext ctx, TextRenderer tr, String s,
                            int x, int y, int h, int color) {
        left(ctx, tr, HarborUi.t(s), x, y, h, color);
    }

    /** texte aligné à DROITE (le bord droit du texte est à rightX), centré vert. */
    public static void right(DrawContext ctx, TextRenderer tr, Text t,
                             int rightX, int y, int h, int color) {
        ctx.drawText(tr, t, rightX - tr.getWidth(t), y + (h - TEXT_H) / 2 + 1, color, false);
    }

    public static void right(DrawContext ctx, TextRenderer tr, String s,
                             int rightX, int y, int h, int color) {
        right(ctx, tr, HarborUi.t(s), rightX, y, h, color);
    }

    // ── TITRE / EN-TÊTE ──────────────────────────────────────────────────────

    /** TITRE de section sur une baseline nette, fonte Glofin (harbor:title) avec
     *  CLAMP : si le titre large déborde de {@code maxW}, on bascule sur la fonte
     *  lisible (harbor:smooth) — piège connu (harbor:title est large). */
    public static void title(DrawContext ctx, TextRenderer tr, int x, int y,
                             String label, int maxW, int color) {
        title(ctx, tr, x, y, HarborUi.big(label), maxW, color);
    }

    /** même titre, à partir d'un {@link Text} déjà construit en fonte
     *  {@code harbor:title} (évite de reconstruire {@code HarborUi.big(label)}
     *  à chaque frame côté appelant). */
    public static void title(DrawContext ctx, TextRenderer tr, int x, int y,
                             Text label, int maxW, int color) {
        if (tr.getWidth(label) > maxW)
            ctx.drawText(tr, HarborUi.t(label.getString()), x, y + 4, color, false);
        else
            ctx.drawText(tr, label, x, y, color, false);
    }

    /** en-tête de sous-section : petit libellé or en capitales (repère de bloc). */
    public static void sectionHeader(DrawContext ctx, TextRenderer tr, int x, int y, String label) {
        sectionHeader(ctx, tr, x, y, HarborUi.t("§6" + label.toUpperCase()));
    }

    /** même en-tête, à partir d'un {@link Text} déjà construit (évite la
     *  concaténation + {@code HarborUi.t(...)} à chaque frame côté appelant). */
    public static void sectionHeader(DrawContext ctx, TextRenderer tr, int x, int y, Text label) {
        ctx.drawText(tr, label, x, y, GOLD, false);
    }

    /** pastille d'info (pilule) posée en haut-droite d'un dossier : bord droit à
     *  {@code rightX}, texte centré. Renvoie la largeur occupée. */
    public static int badge(DrawContext ctx, TextRenderer tr, Text t, int rightX, int y, int h, int color) {
        int w = tr.getWidth(t) + 20;
        HarborShaders.rrect(ctx, rightX - w, y, w, h, h / 2f, 0x4D0F2168);
        label(ctx, tr, t, rightX - w, y, w, h, color);
        return w;
    }

    public static int badge(DrawContext ctx, TextRenderer tr, String s, int rightX, int y, int h, int color) {
        return badge(ctx, tr, HarborUi.t(s), rightX, y, h, color);
    }

    // ── BOUTON STANDARD ───────────────────────────────────────────────────────

    /** teste si (mx,my) survole la boîte (x,y,w,h). Utilitaire partagé. */
    public static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    /** TOUCHE standard, 100 % SDF — DA « timbre ». TOUS les écrans passent par
     *  là, donc les boutons sont identiques partout.
     *
     *  <p>Trois choses ont changé par rapport à la pilule d'origine :
     *  <ul>
     *    <li><b>coins chanfreinés</b> au lieu du rayon {@code h/2} : une pilule
     *        posée sur un panneau chanfreiné jurait — deux langages de forme.</li>
     *    <li><b>ombre rasante</b> : l'ancienne (opacité 29 %, flou 6→8, décalage
     *        2 px) écrasait la touche et lui donnait un air d'autocollant.</li>
     *    <li><b>material toon</b> (contour + biseau + grain dérivés) au lieu de
     *        {@code embossTop} : 1 quad au lieu d'une dizaine, et le relief suit
     *        le chanfrein au lieu de bandes droites qui débordaient des coins.</li>
     *  </ul>
     *  Le libellé passe en graisse Bold — c'est une action, elle doit peser. */
    public static void button(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                              Text label, boolean hovered, boolean enabled, int accent) {
        if (w <= 0 || h <= 0) return;
        int base = enabled ? accent : mix(accent, NAVY, 0.62f);
        int lift = hovered && enabled ? 1 : 0;
        float ch = Math.min(7f, h * 0.30f);          // chanfrein proportionné
        HarborShaders.shadow(ctx, x + 1, y + 2 + lift, w - 3, h - 3, ch, 3.5f, 0x2E000000);
        int col = hovered && enabled ? brighten(base, 14) : base;
        HarborShaders.key(ctx, x, y - lift, w - 3, h - 3, ch, col, true);
        int tc = enabled ? (luma(col) > 150 ? INK : CREAM) : 0x99B9C6CC;
        label(ctx, tr, HarborUi.bold(label), x, y - lift, w - 3, h - 3, tc);
    }

    public static void button(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                              String s, boolean hovered, boolean enabled, int accent) {
        button(ctx, tr, x, y, w, h, HarborUi.t(s), hovered, enabled, accent);
    }

    /** bouton actif accent vert par défaut. */
    public static void button(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h,
                              String s, boolean hovered) {
        button(ctx, tr, x, y, w, h, HarborUi.t(s), hovered, true, GREEN);
    }

    /** petit bouton-icône (glyphe centré), coins chanfreinés comme les touches.
     *  Sous 12 px, {@link HarborShaders#key} retombe seul sur une forme nue :
     *  à cette taille un contour dérivé mangerait toute la face. */
    public static void iconButton(DrawContext ctx, TextRenderer tr, int x, int y, int s,
                                  String glyph, boolean hovered, int col) {
        HarborShaders.key(ctx, x, y, s, s, Math.min(5f, s * 0.28f),
                hovered ? col : (col & 0x66FFFFFF) | 0x66000000, true);
        label(ctx, tr, HarborUi.bold(HarborUi.t(glyph)), x, y, s, s, hovered ? NAVY : CREAM);
    }

    // ── LIGNE DE LISTE ────────────────────────────────────────────────────────

    /** fond d'une ligne de liste à hauteur constante (états sélection / survol). */
    public static void rowBg(DrawContext ctx, int x, int y, int w, int h,
                             boolean selected, boolean hovered) {
        HarborShaders.rrect(ctx, x, y, w, h, 9,
                selected ? 0x552AA88C : hovered ? 0x22FFFFFF : SLOT_BG);
        if (selected) HarborShaders.outline(ctx, x, y, w, h, 9, 1.2f, 0xAA5AE68C);
    }

    /** barre de défilement verticale standard (piste + poucet). */
    public static void scrollbar(DrawContext ctx, int sx, int sy, int trackH,
                                 int total, int visible, int start) {
        if (total <= visible) return;
        float frac = visible / (float) total;
        float pos = start / (float) Math.max(1, total - visible);
        float thumbH = Math.max(18, trackH * frac);
        HarborShaders.rrect(ctx, sx, sy, 3, trackH, 1.5f, 0x33FFFFFF);
        HarborShaders.rrect(ctx, sx, sy + (trackH - thumbH) * pos, 3, thumbH, 1.5f, 0xAA5AE68C);
    }

    // ── GRILLE DE CASES (toggles type nœuds de perms) ───────────────────────────

    /** case à cocher + libellé sur la MÊME ligne de base. {@code state} :
     *  0 = éteint, 1 = accordé (vert ✔), 2 = nié (rouge ✕). */
    public static void checkbox(DrawContext ctx, TextRenderer tr, int x, int y,
                                int state, String label) {
        HarborShaders.rrect(ctx, x, y, BOX, BOX, 3,
                state == 1 ? TEAL : state == 2 ? 0xFFD64538 : 0x44101C2E);
        HarborShaders.embossInset(ctx, x, y, BOX, BOX, 3);   // case creusée
        if (state == 1) HarborLayout.label(ctx, tr, HarborUi.t("✔"), x, y, BOX, BOX, NAVY);
        else if (state == 2) HarborLayout.label(ctx, tr, HarborUi.t("✕"), x, y, BOX, BOX, CREAM);
        ctx.drawText(tr, HarborUi.t(label), x + BOX + 6, y + (BOX - TEXT_H) / 2 + 1,
                state == 1 ? CREAM : state == 2 ? 0xFFFFB0A8 : PALE, false);
    }

    // ── COLONNES ÉGALES (split avec gouttières) ─────────────────────────────────

    /** largeur d'une colonne parmi n dans une largeur totale (gouttière gut). */
    public static int colW(int totalW, int gut, int n) {
        return (totalW - gut * (n - 1)) / n;
    }

    /** abscisse gauche de la i-ème colonne. */
    public static int colX(int x, int totalW, int gut, int n, int i) {
        return x + i * (colW(totalW, gut, n) + gut);
    }

    // ── STACK VERTICAL (curseur y réutilisé, ZÉRO alloc par frame) ───────────────

    /** empileur vertical : un curseur {@code y} qui avance régulièrement. Les
     *  écrans en CACHENT une instance en champ et appellent {@link #reset} chaque
     *  frame — aucune allocation. Fini les {@code cy+40/54/78} magiques. */
    public static final class Stack {
        public int x, y, w;
        private int startY;

        public Stack reset(int x, int y, int w) {
            this.x = x; this.y = y; this.w = w; this.startY = y; return this;
        }

        /** réserve une bande de hauteur h et renvoie son y (avance le curseur). */
        public int take(int h) { int r = y; y += h; return r; }

        /** réserve une bande h + gouttière g. */
        public int take(int h, int g) { int r = y; y += h + g; return r; }

        /** avance le curseur d'une gouttière libre. */
        public void gap(int g) { y += g; }

        /** hauteur totale consommée depuis le reset. */
        public int used() { return y - startY; }
    }

    // ── couleurs (utilitaires internes) ─────────────────────────────────────────

    static int brighten(int argb, int d) {
        int r = Math.min(255, ((argb >> 16) & 0xFF) + d);
        int g = Math.min(255, ((argb >> 8) & 0xFF) + d);
        int b = Math.min(255, (argb & 0xFF) + d);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** mélange lin. de deux ARGB (f = poids de b). */
    static int mix(int a, int b, float f) {
        int aa = (int) (((a >>> 24) & 0xFF) * (1 - f) + ((b >>> 24) & 0xFF) * f);
        int ar = (int) (((a >> 16) & 0xFF) * (1 - f) + ((b >> 16) & 0xFF) * f);
        int ag = (int) (((a >> 8) & 0xFF) * (1 - f) + ((b >> 8) & 0xFF) * f);
        int ab = (int) ((a & 0xFF) * (1 - f) + (b & 0xFF) * f);
        return (aa << 24) | (ar << 16) | (ag << 8) | ab;
    }

    static int luma(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    // ══════════════════════════════════════════════════════════════════════
    //  PANNEAU CODÉ — le remplaçant unique des fonds d'écran en PNG
    // ──────────────────────────────────────────────────────────────────────
    //  Objectif : des interfaces SIMPLES et lisibles, pas des affiches. Les
    //  écrans chargeaient des panneaux matriciels (jusqu'à 3731 × 2058 px)
    //  qui coûtent en mémoire, floutent selon la résolution et bloquent toute
    //  retouche sans passer par un logiciel d'image.
    //
    //  Trois plans, c'est tout — c'est ce qui « plaît » sans fatiguer l'œil :
    //    1. une ombre portée dure (donne le relief, façon carte de jeu) ;
    //    2. un corps plein sombre (le texte clair dessus est toujours lisible) ;
    //    3. un liseré menthe fin (rattache l'écran à la marque Harbor).
    //
    //  Conversion d'un écran existant = remplacer son `drawTexture` /
    //  `nineSlice` de fond par UN appel à {@link #panel}. Le contenu (slots,
    //  listes, boutons) n'est jamais touché.
    // ══════════════════════════════════════════════════════════════════════

    /** rayon des coins — assez doux pour être moderne, assez net pour rester sobre. */
    public static final float PANEL_R = 6f;
    /** corps du panneau : vert-pierre profond, contraste AAA avec le crème. */
    public static final int PANEL_BODY = 0xFF1B3A33;
    /** liseré : menthe sourde, la couleur de marque sans crier. */
    public static final int PANEL_EDGE = 0xFF3E7A68;
    /** ombre portée : dure et décalée, jamais un flou. */
    public static final int PANEL_SHADOW = 0x8C05100D;
    /** encre des titres posés sur le panneau. */
    public static final int PANEL_INK = 0xFFCFF5E4;

    /** Fond d'écran standard : ombre + corps + liseré, en un appel. */
    public static void panel(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.rrect(ctx, x + 4, y + 5, w, h, PANEL_R, PANEL_SHADOW);
        HarborShaders.rrect(ctx, x, y, w, h, PANEL_R, PANEL_BODY);
        HarborShaders.outline(ctx, x, y, w, h, PANEL_R, 2f, PANEL_EDGE);
    }

    /** Sous-panneau (liste, encart) : même langage, un cran plus discret. */
    public static void inset(DrawContext ctx, int x, int y, int w, int h) {
        HarborShaders.rrect(ctx, x, y, w, h, 4f, 0x6605100D);
        HarborShaders.outline(ctx, x, y, w, h, 4f, 1.2f, 0x593E7A68);
    }
}
