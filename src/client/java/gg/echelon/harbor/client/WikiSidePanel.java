package gg.echelon.harbor.client;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * PANNEAU WIKI LATÉRAL — le wiki DANS l'inventaire, façon JEI.
 *
 * <p>La commande {@code /wiki} ({@link WikiScreen}) reste le « grand écran » :
 * articles rédigés, fiches longues. Mais un guide qu'il faut aller chercher à la
 * commande n'est jamais consulté. Ce panneau-ci est l'autre moitié : il est
 * <b>toujours là</b>, collé au bord droit, dans l'inventaire du joueur comme
 * dans n'importe quel coffre ou machine — on cherche un objet, on clique, on
 * voit sa recette, sans fermer ce qu'on faisait.</p>
 *
 * <h2>Accrochage — API d'écran de Fabric, aucun mixin</h2>
 * <p>{@link ScreenEvents#AFTER_INIT} filtre les {@link HandledScreen} (donc
 * TOUS les écrans à conteneur : inventaire, coffres, fourneaux, machines
 * Harbor), puis :</p>
 * <ul>
 *   <li>{@link ScreenEvents#afterRender} dessine le panneau APRÈS l'écran —
 *       il passe donc au-dessus de l'inventaire vanilla sans le masquer ;</li>
 *   <li>{@link ScreenMouseEvents#allowMouseClick} / {@code allowMouseScroll}
 *       ne consomment un clic ou une molette que <b>dans</b> le panneau : les
 *       clics sur les slots vanilla ne sont jamais volés ;</li>
 *   <li>{@link ScreenKeyboardEvents#allowKeyPress} n'avale les touches que
 *       quand la barre de recherche a le focus — c'est ce qui empêche
 *       {@code E} de refermer l'inventaire pendant qu'on tape « emerald »
 *       (même parade que l'inventaire créatif vanilla).</li>
 * </ul>
 * <p>La barre de recherche est un vrai {@link TextFieldWidget} ajouté aux
 * enfants de l'écran via {@link Screens#getButtons} : c'est la seule façon de
 * recevoir {@code charTyped} (Fabric n'expose pas d'événement de caractère), et
 * ça donne gratuitement curseur, sélection, presse-papiers et IME. Elle est
 * <b>re-dessinée</b> par nous par-dessus le panneau ; son rendu d'origine, sous
 * la texture opaque, est invisible.</p>
 *
 * <h2>Le mot-symbole passe EN DERNIER</h2>
 * <p>Le « WIKI » graffiti déborde au-dessus du cadre et <b>replonge</b> dedans :
 * sa dernière encre est à {@code y = 597} sur les 2 536 px du PNG (mesuré, pas
 * estimé). Le contenu commence donc sous {@link #CONTENT_T} = 610, et la bande
 * {@code [0, CONTENT_T]} du PNG est <b>re-blittée en tout dernier</b>, après un
 * {@code ctx.draw()} qui vide le batch vanilla — c'est la règle du mod
 * ({@code KitsScreen}, {@code DungeonsScreen}, {@code EcheloniumScreen}) et la
 * seule garantie que le logo ne passe jamais derrière un item ou un texte.</p>
 */
public final class WikiSidePanel {

    // ══ ASSET ═════════════════════════════════════════════════════════════
    private static final Identifier TEX = Identifier.of("harbor", "textures/gui/wiki/wikiinventory.png");

    /** dimensions natives du PNG (mesurées). */
    private static final int IMG_W = 1849, IMG_H = 2536;
    /** le PNG porte 241 px de marge TRANSPARENTE de chaque côté : on ne blitte
     *  que la bande utile, sinon le panneau paraîtrait 35 % trop étroit. */
    private static final int SRC_X = 241, SRC_W = 1367;
    /** haut du CADRE (le mot-symbole déborde au-dessus de cette ligne). */
    private static final int CARD_T = 285;
    /** dernière encre du mot-symbole mesurée à y≈597 → contenu sous 610. */
    private static final int CONTENT_T = 610;
    /** intérieur clair, en x SOURCE relatif à {@link #SRC_X} (309 et 1539 absolus). */
    private static final int IL = 309 - SRC_X, IR = 1539 - SRC_X;
    /** bas de l'intérieur clair (le dégradé du bord commence à 2467). */
    private static final int CARD_IB = 2465;

    /** sous cette largeur dessinée le panneau devient illisible → il s'efface. */
    private static final int MIN_W = 84;

    // ══ ENCRES (les mêmes que WikiScreen : même DA menthe) ════════════════
    private static final int INK = 0xFF13314B;
    private static final int INK_SOFT = 0xB313314B;
    private static final int FIELD_BG = 0x7013314B;
    private static final int SLOT_DEEP = 0x2E13314B;
    private static final int SLOT_EDGE = 0x2213314B;
    private static final int CELL_HOVER = 0x4413314B;
    private static final int CELL_HARBOR = 0x33C08A3E;
    private static final int MULTI = 0xFF0A6552;
    private static final int TRACK = 0x2613314B;
    private static final int THUMB = 0xAA13314B;
    private static final int TAB_MINT = 0xFFB7FDE7;
    private static final int TAB_EDGE = 0xFF0E2845;

    private static final int CELL = 18;      // côté d'une case d'item
    private static final int HEAD_H = 12;    // hauteur de la barre de recherche
    private static final int FOOT_H = 11;    // hauteur du pied (compteur / pagination)

    // ══ ACCROCHAGE ════════════════════════════════════════════════════════

    /** écrans déjà équipés d'écouteurs. {@code AFTER_INIT} refire sur la MÊME
     *  instance à chaque redimensionnement : sans ce garde-fou on empilerait un
     *  panneau de plus par resize. Weak → jamais de rétention d'écran fermé. */
    private static final java.util.Set<Screen> HOOKED =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private static TextFieldWidget field;
    private static Screen owner;

    private WikiSidePanel() {}

    public static void init() {
        WikiPanelOptions.load();
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!eligible(screen)) return;
            // le champ doit être RE-ajouté à chaque init (resize vide les enfants)
            attachField(screen);
            if (!HOOKED.add(screen)) return;
            ScreenEvents.afterRender(screen).register(WikiSidePanel::render);
            ScreenMouseEvents.allowMouseClick(screen).register(WikiSidePanel::onClick);
            ScreenMouseEvents.allowMouseScroll(screen).register(WikiSidePanel::onScroll);
            ScreenKeyboardEvents.allowKeyPress(screen).register(WikiSidePanel::onKey);
        });
    }

    /** tout écran à conteneur, SAUF le créatif (il a déjà sa recherche et ses
     *  onglets — deux barres de recherche superposées seraient un piège) et
     *  sauf nos propres écrans (ils portent déjà leur wiki). */
    private static boolean eligible(Screen screen) {
        if (!(screen instanceof HandledScreen<?>)) return false;
        if (screen instanceof CreativeInventoryScreen) return false;
        Class<?> c = screen.getClass();
        while (c.getEnclosingClass() != null) c = c.getEnclosingClass();
        return !c.getName().startsWith("gg.echelon.harbor.");
    }

    private static void attachField(Screen screen) {
        MinecraftClient mc = MinecraftClient.getInstance();
        String prev = field == null ? "" : field.getText();
        TextFieldWidget f = new TextFieldWidget(mc.textRenderer, 0, 0, 60, 10, Text.empty());
        f.setDrawsBackground(false);
        f.setMaxLength(48);
        f.setEditableColor(0xFFF4F9FC);
        f.setPlaceholder(t(tr("harbor.ui.wiki.craft.search")));
        f.setText(prev);
        f.setChangedListener(WikiSidePanel::onQuery);
        f.visible = false;
        Screens.getButtons(screen).add(f);
        field = f;
        owner = screen;
        onQuery(prev);
    }

    // ══ ÉTAT (statique : le panneau survit au changement d'écran) ═════════

    /** requête repliée (minuscule, sans accents). */
    private static String query = "";
    /** clé du filtre déjà appliqué — le filtrage ne tourne QUE sur changement. */
    private static String filterKey = null;
    private static int[] filt = new int[0];
    private static int filtCount;

    private static float scroll, scrollTarget, scrollMax;

    /** objet dont on regarde la fiche ; vide = grille. */
    private static ItemStack focus = ItemStack.EMPTY;
    /** vrai = « utilisé dans », faux = « comment l'obtenir ». */
    private static boolean uses;
    private static int page;
    private static List<WikiRecipes.Shown> sheet = List.of();
    /** pile de retour : {focus, uses, page, scroll}. */
    private static final ArrayDeque<Object[]> history = new ArrayDeque<>();

    private static WikiItemIndex index;
    /** catalogue pour lequel {@link #filt} a été bâti (identité, pas contenu). */
    private static WikiItemIndex filterIndex;
    private static WikiRecipes catalog;

    // ── caches de texte (reconstruits UNIQUEMENT au changement de valeur) ──
    private static Text countText;
    private static int countFor = -1;
    private static Text nameText, subText, stationText, cookText, pageText;
    private static int nameFitW = -1;
    private static Text emptyText, noRecipeText, noUsesText;

    // ── géométrie recalculée par layout() (partagée rendu ↔ entrées) ──────
    private static float scale;
    private static int px, py, pw, ph;          // rect du PNG à l'écran
    private static int cardTop;                 // haut du cadre (hors débord)
    private static int cx, cy, cw, cbot;        // zone de contenu intérieure
    private static int headY, gridX, gridY, gridW, gridH, cols;
    private static int togX, togY, togS;        // bouton repli (panneau déplié)
    private static int hdlX, hdlY, hdlW, hdlH;  // onglet de rappel (panneau replié)
    private static int backX, backY, backS;     // bouton retour (mode fiche)
    private static int prevX, nextX, pageY, pageS;

    // ── survol de la fiche : tableaux réutilisés, zéro allocation ─────────
    private static final int[] hotX = new int[24], hotY = new int[24];
    private static final ItemStack[] hotStack = new ItemStack[24];
    private static int hotCount;
    private static ItemStack tooltip = ItemStack.EMPTY;

    // ══ GÉOMÉTRIE ═════════════════════════════════════════════════════════

    /**
     * Échelle et rectangles. Même PRINCIPE que les écrans pleins du mod
     * ({@code s = min(0.84·h/IMG_H, 0.90·w/IMG_W)}) mais adapté à un panneau
     * latéral : la hauteur disponible commande, la largeur est <b>bornée</b> à
     * 30 % de l'écran ET à la moitié de la place restante à droite de la GUI
     * vanilla (176 px + marge) — le panneau ne peut donc jamais recouvrir
     * l'inventaire. Sous {@link #MIN_W} px de large il s'efface complètement.
     *
     * @return faux si l'écran est trop petit pour l'afficher.
     */
    private static boolean layout(int w, int h) {
        float room = Math.min(0.30f * w, Math.max(0f, (w - 190) * 0.5f));
        float s = Math.min(0.96f * h / IMG_H, room / SRC_W);
        int dw = (int) (SRC_W * s);
        if (dw < MIN_W) return false;
        scale = s;
        pw = dw;
        ph = (int) (IMG_H * s);
        px = w - pw - 2;
        py = (h - ph) / 2;
        cardTop = py + (int) (CARD_T * s);

        cx = px + (int) (IL * s);
        cw = (int) ((IR - IL) * s);
        cy = py + (int) (CONTENT_T * s);
        cbot = py + (int) (CARD_IB * s);

        headY = cy;
        togS = 11;
        togX = cx + cw - togS;
        togY = headY + (HEAD_H - togS) / 2;

        // onglet de rappel : même rectangle en rendu et en clic, calculé ICI
        hdlW = 13; hdlH = 30;
        hdlX = px + pw - hdlW;
        hdlY = py + ph / 2 - hdlH / 2;

        int top = headY + HEAD_H + 4;
        int bot = cbot - FOOT_H - 3;
        gridW = cw - 5;                       // 5 px réservés à la scrollbar
        cols = Math.max(1, gridW / CELL);
        gridX = cx + (gridW - cols * CELL) / 2;
        gridY = top;
        gridH = Math.max(0, bot - top);

        backS = 9;
        backX = cx;
        backY = gridY;
        pageS = 9;
        pageY = cbot - FOOT_H;
        prevX = cx + cw - pageS * 2 - 22;
        nextX = cx + cw - pageS;
        return true;
    }

    private static boolean inPanel(double mx, double my) {
        return mx >= px && mx < px + pw && my >= cardTop && my < py + ph;
    }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    private static void render(Screen screen, DrawContext ctx, int mx, int my, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || field == null) { hideField(); return; }
        if (!layout(screen.width, screen.height)) { hideField(); return; }
        if (WikiPanelOptions.collapsed) {
            hideField();
            drawHandle(ctx, mx, my);
            return;
        }

        index = WikiItemIndex.get();
        applyFilter();
        ensureText();
        tooltip = ItemStack.EMPTY;
        hotCount = 0;

        // ── PASSE 1 : texture du panneau + toutes les formes vectorielles ──
        ctx.drawTexture(TEX, px, py, pw, ph, SRC_X, 0, SRC_W, IMG_H, IMG_W, IMG_H);

        // barre de recherche : creux sombre (texte clair lisible dessus)
        int fieldW = cw - togS - 4;
        HarborShaders.rrect(ctx, cx, headY, fieldW, HEAD_H, HEAD_H / 2f, FIELD_BG);
        // bouton de repli « ▶ »
        boolean togHov = hit(mx, my, togX, togY, togS, togS);
        HarborShaders.rrect(ctx, togX, togY, togS, togS, 3f, togHov ? 0xCC13314B : 0x5513314B);

        boolean browsing = focus.isEmpty();
        if (gridH > 0) {
            ctx.enableScissor(cx, gridY, cx + cw, gridY + gridH);
            if (browsing) shapesGrid(ctx, mx, my);
            else shapesSheet(ctx, mx, my);
            ctx.draw();
            // ── PASSE 2 : items ──
            if (browsing) itemsGrid(ctx, mx, my);
            else itemsSheet(ctx, mx, my);
            ctx.draw();
            ctx.disableScissor();
        }

        if (browsing) {
            scrollbar(ctx);
        } else if (sheet.size() > 1) {
            boolean ph1 = hit(mx, my, prevX, pageY, pageS, pageS);
            boolean nh = hit(mx, my, nextX, pageY, pageS, pageS);
            HarborShaders.rrect(ctx, prevX, pageY, pageS, pageS, 3f, ph1 ? 0x8813314B : 0x3313314B);
            HarborShaders.rrect(ctx, nextX, pageY, pageS, pageS, 3f, nh ? 0x8813314B : 0x3313314B);
        }
        ctx.draw();

        // ── PASSE 3 : textes ──
        field.setX(cx + 5);
        field.setY(headY + (HEAD_H - 8) / 2);
        field.setWidth(fieldW - 10);
        field.visible = true;
        field.render(ctx, mx, my, delta);

        ctx.drawText(mc.textRenderer, t("▶"), togX + 3, togY + 2, 0xFFF4F9FC, false);

        if (browsing) {
            ctx.drawText(mc.textRenderer, countText, cx, cbot - FOOT_H + 1, INK_SOFT, false);
            if (filtCount == 0) {
                HarborLayout.label(ctx, mc.textRenderer, emptyText, cx, gridY, cw,
                        Math.min(gridH, 30), INK_SOFT);
            }
        } else {
            textSheet(ctx, mc);
        }

        // ── EN DERNIER : le mot-symbole. ctx.draw() vide d'abord TOUT le batch
        // (textes compris) pour que la bande re-blittée soit vraiment au-dessus.
        ctx.draw();
        ctx.drawTexture(TEX, px, py, pw, (int) (CONTENT_T * scale),
                SRC_X, 0, SRC_W, CONTENT_T, IMG_W, IMG_H);
        ctx.draw();

        // ── INFOBULLE HARBOR — la MÊME que dans l'inventaire normal.
        // Un joueur ne doit voir aucune différence entre survoler un objet dans
        // ses slots (interception de drawMouseoverTooltip par HandledScreenMixin)
        // et le survoler ici : même carte crème, même liseré brun, même rareté,
        // mêmes lignes HarborTooltipInfo. On appelle donc le MÊME renderer —
        // rien n'est redessiné à la main, il n'y a pas de deuxième version du
        // tooltip à maintenir.
        //
        // Placement : HarborTooltip pose la carte à mouseX+14 et se RABAT à
        // mouseX-w-14 dès que le bord droit sortirait de l'écran, puis clampe y
        // dans [4, sh-h-4]. Le panneau étant collé au bord droit, la carte part
        // donc systématiquement vers la GAUCHE, au-dessus de l'inventaire, sans
        // jamais déborder en haut ni en bas.
        //
        // Ordre : on est APRÈS le ctx.draw() qui a scellé le re-blit du
        // mot-symbole, et HarborTooltip translate de +400 en z — la carte passe
        // donc au-dessus du panneau ET du graffiti, comme partout dans le mod
        // (CodexScreen, WikiScreen).
        //
        // Coût : HarborTooltip.build() (lignes vanilla, stats, HarborTooltipInfo,
        // mesures) est mis en cache par pile côté HarborTooltip — survoler un
        // objet le calcule une fois, pas soixante fois par seconde.
        if (!tooltip.isEmpty()) HarborTooltip.render(ctx, mx, my, tooltip);
    }

    /** onglet de rappel quand le panneau est replié : au bord droit, à mi-hauteur. */
    private static void drawHandle(DrawContext ctx, int mx, int my) {
        boolean hov = hit(mx, my, hdlX, hdlY, hdlW, hdlH);
        HarborShaders.rrect(ctx, hdlX, hdlY, hdlW, hdlH, 5f, hov ? TAB_MINT : 0xCCB7FDE7);
        HarborShaders.outline(ctx, hdlX, hdlY, hdlW, hdlH, 5f, 1.2f, TAB_EDGE);
        ctx.draw();
        ctx.drawText(MinecraftClient.getInstance().textRenderer, t("◀"),
                hdlX + 4, hdlY + hdlH / 2 - 4, INK, false);
        ctx.draw();
    }

    // ── grille d'objets ───────────────────────────────────────────────────

    private static void shapesGrid(DrawContext ctx, int mx, int my) {
        int rows = (filtCount + cols - 1) / cols;
        scrollMax = Math.max(0, rows * CELL - gridH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, scrollMax);
        scroll = ease(scroll, scrollTarget);
        int sc = (int) scroll;
        int hover = gridIndexAt(mx, my);
        int first = Math.max(0, sc / CELL * cols);
        int last = Math.min(filtCount, first + cols * (gridH / CELL + 2));
        for (int i = first; i < last; i++) {
            int ix = gridX + (i % cols) * CELL, iy = gridY + (i / cols) * CELL - sc;
            if (i == hover) HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HOVER);
            else if (index.harbor[filt[i]]) HarborShaders.rrect(ctx, ix, iy, CELL, CELL, 4, CELL_HARBOR);
        }
    }

    private static void itemsGrid(DrawContext ctx, int mx, int my) {
        int sc = (int) scroll;
        int first = Math.max(0, sc / CELL * cols);
        int last = Math.min(filtCount, first + cols * (gridH / CELL + 2));
        int hover = gridIndexAt(mx, my);
        for (int i = first; i < last; i++) {
            int ix = gridX + (i % cols) * CELL, iy = gridY + (i / cols) * CELL - sc;
            ItemStack s = index.items.get(filt[i]);
            ctx.drawItem(s, ix + 1, iy + 1);
            if (i == hover) tooltip = s;
        }
    }

    private static void scrollbar(DrawContext ctx) {
        if (scrollMax <= 0 || gridH <= 0) return;
        int sx = cx + cw - 3;
        float thumb = Math.max(12f, gridH * (gridH / (float) (gridH + scrollMax)));
        float pos = scroll / scrollMax;
        HarborShaders.rrect(ctx, sx, gridY, 3, gridH, 1.5f, TRACK);
        HarborShaders.rrect(ctx, sx, gridY + (gridH - thumb) * pos, 3, thumb, 1.5f, THUMB);
    }

    // ── fiche de recette ──────────────────────────────────────────────────

    /** y du haut de la grille de recette (sous le nom et le sous-titre). */
    private static int sheetTop() { return gridY + 22; }

    private static void shapesSheet(DrawContext ctx, int mx, int my) {
        boolean bh = hit(mx, my, backX, backY, backS, backS);
        HarborShaders.rrect(ctx, backX, backY, backS, backS, 3f, bh ? 0x8813314B : 0x3313314B);
        if (sheet.isEmpty()) return;
        WikiRecipes.Shown sh = sheet.get(MathHelper.clamp(page, 0, sheet.size() - 1));
        int n = sh.cols() * sh.rows();
        int gw = sh.cols() * CELL;
        int total = gw + 12 + CELL;
        int ox = cx + Math.max(0, (cw - total) / 2);
        int gy = sheetTop();
        int resX = ox + gw + 12, resY = gy + (sh.rows() * CELL - CELL) / 2;
        for (int i = 0; i < n; i++) slotShape(ctx, ox + (i % sh.cols()) * CELL, gy + (i / sh.cols()) * CELL, mx, my);
        slotShape(ctx, resX, resY, mx, my);
        for (int i = 0; i < n; i++) {
            if (sh.cells()[i].length <= 1) continue;
            HarborShaders.rrect(ctx, ox + (i % sh.cols()) * CELL + CELL - 5,
                    gy + (i / sh.cols()) * CELL + 2, 3, 3, 1.5f, MULTI);
        }
    }

    private static void slotShape(DrawContext ctx, int sx, int sy, int mx, int my) {
        boolean hov = mx >= sx && mx < sx + CELL && my >= sy && my < sy + CELL;
        HarborShaders.rrect(ctx, sx, sy, CELL, CELL, 4, hov ? CELL_HOVER : SLOT_DEEP);
        HarborShaders.outline(ctx, sx, sy, CELL, CELL, 4, 1f, SLOT_EDGE);
    }

    private static void itemsSheet(DrawContext ctx, int mx, int my) {
        if (sheet.isEmpty()) return;
        WikiRecipes.Shown sh = sheet.get(MathHelper.clamp(page, 0, sheet.size() - 1));
        int n = sh.cols() * sh.rows();
        int gw = sh.cols() * CELL;
        int total = gw + 12 + CELL;
        int ox = cx + Math.max(0, (cw - total) / 2);
        int gy = sheetTop();
        int resX = ox + gw + 12, resY = gy + (sh.rows() * CELL - CELL) / 2;
        long slot = Util.getMeasuringTimeMs() / 1000L;   // ~1 s par variante, comme JEI
        for (int i = 0; i < n; i++) {
            ItemStack[] cell = sh.cells()[i];
            if (cell.length == 0) continue;
            putItem(ctx, cell[(int) (slot % cell.length)],
                    ox + (i % sh.cols()) * CELL, gy + (i / sh.cols()) * CELL, mx, my);
        }
        putItem(ctx, sh.result(), resX, resY, mx, my);
    }

    private static void putItem(DrawContext ctx, ItemStack s, int sx, int sy, int mx, int my) {
        if (s == null || s.isEmpty()) return;
        ctx.drawItem(s, sx + 1, sy + 1);
        if (hotCount < hotX.length) {
            hotX[hotCount] = sx; hotY[hotCount] = sy; hotStack[hotCount] = s; hotCount++;
        }
        if (mx >= sx && mx < sx + CELL && my >= sy && my < sy + CELL) tooltip = s;
    }

    private static void textSheet(DrawContext ctx, MinecraftClient mc) {
        var tr = mc.textRenderer;
        ctx.drawText(tr, t("◀"), backX + 2, backY + 1, 0xFFF4F9FC, false);
        int nx = backX + backS + 4;
        if (nameFitW != cw - backS - 4) {
            nameFitW = cw - backS - 4;
            nameText = clip(tr, HarborUi.bold(t(focus.getName().getString())), nameFitW);
        }
        ctx.drawText(tr, nameText, nx, backY + 1, INK, false);
        ctx.drawText(tr, subText, cx, backY + 11, INK_SOFT, false);
        if (sheet.isEmpty()) {
            ctx.drawText(tr, uses ? noUsesText : noRecipeText, cx, sheetTop() + 4, INK_SOFT, false);
            return;
        }
        ctx.drawText(tr, stationText, cx, cbot - FOOT_H + 1, INK_SOFT, false);
        if (cookText != null) {
            ctx.drawText(tr, cookText, cx, sheetTop() + sheetRows() * CELL + 3, INK_SOFT, false);
        }
        if (sheet.size() > 1) {
            ctx.drawText(tr, t("‹"), prevX + 3, pageY + 1, 0xFFF4F9FC, false);
            ctx.drawText(tr, t("›"), nextX + 3, pageY + 1, 0xFFF4F9FC, false);
            ctx.drawText(tr, pageText, prevX + pageS + 3, pageY + 1, INK, false);
        }
        // la flèche « → » entre la grille et le résultat
        WikiRecipes.Shown sh = sheet.get(MathHelper.clamp(page, 0, sheet.size() - 1));
        int gw = sh.cols() * CELL;
        int ox = cx + Math.max(0, (cw - (gw + 12 + CELL)) / 2);
        int resY = sheetTop() + (sh.rows() * CELL - CELL) / 2;
        ctx.drawText(tr, t("→"), ox + gw + 2, resY + 5, INK, false);
    }

    private static int sheetRows() {
        if (sheet.isEmpty()) return 1;
        return sheet.get(MathHelper.clamp(page, 0, sheet.size() - 1)).rows();
    }

    // ══ FILTRE / CACHES ═══════════════════════════════════════════════════

    private static void onQuery(String raw) {
        query = WikiRecipes.fold(raw == null ? "" : raw.trim());
        filterKey = null;                 // le filtre se ré-applique au rendu suivant
    }

    /** ne fait le travail QUE si la requête ou le catalogue a changé. */
    private static void applyFilter() {
        if (index != filterIndex) {
            // nouveau catalogue (changement de langue / de monde) : les index
            // mémorisés dans l'historique ne veulent plus rien dire.
            filterIndex = index;
            filterKey = null;
            history.clear();
            focus = ItemStack.EMPTY;
            sheet = List.of();
            catalog = null;
            subText = null;
            emptyText = null;             // les libellés i18n suivent la langue
            countFor = -1;
            if (field != null) field.setPlaceholder(t(tr("harbor.ui.wiki.craft.search")));
        }
        if (query.equals(filterKey)) return;
        filterKey = query;
        if (filt.length < index.folded.length) filt = new int[index.folded.length];
        filtCount = 0;
        for (int i = 0; i < index.folded.length; i++) {
            if (!query.isEmpty() && !index.folded[i].contains(query)) continue;
            filt[filtCount++] = i;
        }
        scroll = scrollTarget = 0;
        countFor = -1;
    }

    private static void ensureText() {
        if (emptyText == null) {
            emptyText = t(tr("harbor.ui.wiki.craft.empty"));
            noRecipeText = t(tr("harbor.ui.wiki.craft.none"));
            noUsesText = t(tr("harbor.ui.wiki.craft.no_uses"));
        }
        if (countFor != filtCount) {
            countFor = filtCount;
            countText = t(tr("harbor.ui.wiki.panel.count", filtCount));
        }
        if (focus.isEmpty() || subText != null) return;
        subText = t(tr(uses ? "harbor.ui.wiki.craft.uses" : "harbor.ui.wiki.craft.how"));
        nameFitW = -1;
        pageText = sheet.size() > 1 ? t((page + 1) + " / " + sheet.size()) : t("");
        if (sheet.isEmpty()) { stationText = t(""); cookText = null; return; }
        WikiRecipes.Shown sh = sheet.get(MathHelper.clamp(page, 0, sheet.size() - 1));
        stationText = HarborUi.bold(t(tr(sh.kind().key)));
        cookText = sh.time() > 0
                ? t(tr("harbor.ui.wiki.craft.cook",
                       String.format(java.util.Locale.ROOT, "%.1f", sh.time() / 20f),
                       String.format(java.util.Locale.ROOT, "%.1f", sh.xp())))
                : null;
    }

    // ══ NAVIGATION ════════════════════════════════════════════════════════

    private static void open(ItemStack stack, boolean asUses) {
        if (stack == null || stack.isEmpty()) return;
        catalog = WikiRecipes.get();
        history.push(new Object[]{focus, uses, page, scrollTarget});
        focus = stack.copyWithCount(1);
        uses = asUses;
        page = 0;
        sheet = asUses ? catalog.usesOf(focus.getItem()) : catalog.recipesFor(focus.getItem());
        scroll = scrollTarget = 0;
        subText = null;
        sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
    }

    private static boolean back() {
        if (history.isEmpty()) return false;
        Object[] st = history.pop();
        focus = (ItemStack) st[0];
        uses = (Boolean) st[1];
        page = (Integer) st[2];
        sheet = focus.isEmpty() ? List.of()
                : uses ? catalog.usesOf(focus.getItem()) : catalog.recipesFor(focus.getItem());
        scroll = scrollTarget = (Float) st[3];
        subText = null;
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 0.9f);
        return true;
    }

    private static void setPage(int p) {
        if (sheet.size() < 2) return;
        int np = Math.floorMod(p, sheet.size());
        if (np == page) return;
        page = np;
        subText = null;
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
    }

    private static void toggle() {
        WikiPanelOptions.collapsed = !WikiPanelOptions.collapsed;
        WikiPanelOptions.save();
        if (WikiPanelOptions.collapsed) hideField();
        sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, WikiPanelOptions.collapsed ? 0.9f : 1.15f);
    }

    // ══ ENTRÉES ═══════════════════════════════════════════════════════════

    private static boolean onClick(Screen screen, double mx, double my, int button) {
        if (field == null || MinecraftClient.getInstance().world == null) return true;
        if (!layout(screen.width, screen.height)) return true;

        if (WikiPanelOptions.collapsed) {
            // seul l'onglet de rappel est cliquable — tout le reste passe à l'écran
            if (hit(mx, my, hdlX, hdlY, hdlW, hdlH)) { toggle(); return false; }
            focusField(screen, false);
            return true;
        }
        if (!inPanel(mx, my)) { focusField(screen, false); return true; }

        // ── à partir d'ici le clic est À NOUS : l'inventaire dessous n'y touche pas
        if (hit(mx, my, togX, togY, togS, togS)) { toggle(); return false; }
        if (hit(mx, my, cx, headY, cw - togS - 4, HEAD_H)) {
            focusField(screen, true);
            return false;
        }
        focusField(screen, false);

        if (focus.isEmpty()) {
            int i = gridIndexAt(mx, my);
            if (i >= 0) open(index.items.get(filt[i]), button == 1);
            return false;
        }
        if (hit(mx, my, backX, backY, backS, backS)) { back(); return false; }
        if (sheet.size() > 1) {
            if (hit(mx, my, prevX, pageY, pageS, pageS)) { setPage(page - 1); return false; }
            if (hit(mx, my, nextX, pageY, pageS, pageS)) { setPage(page + 1); return false; }
        }
        for (int i = 0; i < hotCount; i++) {
            if (hit(mx, my, hotX[i], hotY[i], CELL, CELL)) { open(hotStack[i], button == 1); return false; }
        }
        return false;
    }

    private static boolean onScroll(Screen screen, double mx, double my, double h, double v) {
        if (field == null || WikiPanelOptions.collapsed) return true;
        if (!layout(screen.width, screen.height)) return true;
        if (!hit(mx, my, cx, gridY, cw, gridH)) return true;
        if (focus.isEmpty()) {
            scrollTarget = MathHelper.clamp(scrollTarget - (float) v * CELL * 1.5f, 0, scrollMax);
        } else if (sheet.size() > 1) {
            setPage(page - (int) Math.signum(v));
        }
        return false;
    }

    /**
     * Clavier. Tant que la barre a le focus on avale TOUT sauf Échap : c'est la
     * parade de l'inventaire créatif vanilla, et la seule qui empêche la touche
     * d'inventaire ({@code E} par défaut) de refermer l'écran au milieu d'un mot.
     * {@code charTyped} n'est pas concerné par cette annulation — il arrive par
     * un autre rappel GLFW et atteint bien le champ, qui est un enfant de l'écran.
     */
    private static boolean onKey(Screen screen, int key, int scancode, int mods) {
        if (field == null) return true;
        if (field.visible && field.isFocused() && !WikiPanelOptions.collapsed) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                if (!field.getText().isEmpty()) { field.setText(""); return false; }
                focusField(screen, false);
                return true;                       // champ vide : Échap referme l'écran
            }
            field.keyPressed(key, scancode, mods);
            return false;
        }
        if (!WikiPanelOptions.collapsed && key == GLFW.GLFW_KEY_BACKSPACE && back()) return false;
        return true;
    }

    // ══ UTILITAIRES ═══════════════════════════════════════════════════════

    private static void focusField(Screen screen, boolean on) {
        if (field == null) return;
        if (on) {
            field.visible = true;
            screen.setFocused(field);
            field.setFocused(true);
        } else if (field.isFocused()) {
            field.setFocused(false);
            if (screen.getFocused() == field) screen.setFocused(null);
        }
    }

    private static void hideField() {
        if (field == null || !field.visible) return;
        field.visible = false;
        field.setFocused(false);
        if (owner != null && owner.getFocused() == field) owner.setFocused(null);
    }

    private static int gridIndexAt(double mx, double my) {
        if (cols <= 0 || gridH <= 0) return -1;
        if (mx < gridX || mx >= gridX + cols * CELL || my < gridY || my >= gridY + gridH) return -1;
        int col = (int) ((mx - gridX) / CELL);
        int row = (int) ((my - gridY + (int) scroll) / CELL);
        int i = row * cols + col;
        return (i < 0 || i >= filtCount) ? -1 : i;
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static float ease(float cur, float target) {
        float d = target - cur;
        return Math.abs(d) < 0.4f ? target : cur + d * 0.35f;
    }

    /** tronque un libellé à {@code maxW} px. N'alloue QUE s'il déborde vraiment,
     *  et seulement au changement de largeur / de fiche — jamais par frame. */
    private static Text clip(net.minecraft.client.font.TextRenderer tr, Text src, int maxW) {
        if (maxW <= 0) return Text.empty();
        if (tr.getWidth(src) <= maxW) return src;
        StringBuilder sb = new StringBuilder(src.getString());
        while (sb.length() > 1
                && tr.getWidth(Text.literal(sb + "…").setStyle(src.getStyle())) > maxW) {
            sb.setLength(sb.length() - 1);
        }
        return Text.literal(sb + "…").setStyle(src.getStyle());
    }

    private static void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.playSound(e, 0.4f, pitch);
    }
}
