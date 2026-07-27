package gg.echelon.harbor.client;

import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.game.Market;
import gg.echelon.harbor.network.MarketActionPayload;
import gg.echelon.harbor.network.MarketDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ÉCRAN /HDV — hôtel de vente sur les PNG de la direction
 * ({@code textures/gui/hdv/}). Deux panneaux à la MÊME échelle :
 *
 * <ul>
 *   <li>{@code hdvsell.png} (portrait, à gauche) = LE MENU : solde, vues
 *       (toutes / mes ventes / mes achats), catégories du catalogue, et le
 *       formulaire de mise en vente (choix d'un objet de l'inventaire, prix,
 *       publication).</li>
 *   <li>{@code hdv.png} (paysage, à droite) = LA LISTE : recherche, tri, et
 *       la liste défilante « infinie » des annonces, strictement découpée au
 *       {@code enableScissor}.</li>
 * </ul>
 *
 * <p><b>Wordmark</b> : le graffiti « HÔTEL DE VENTE » est CUIT dans les deux
 * PNG et dépasse au-dessus du cadre. Les textures font 1960 px de haut,
 * wordmark compris : les dessiner en entier, centrées verticalement, suffit à
 * ne jamais le rogner. Sa descente À L'INTÉRIEUR du panneau a été mesurée
 * (y≈690 sur hdv.png, y≈700 sur hdvsell.png) : le contenu commence en dessous
 * ({@link #HDV_IT} / {@link #SELL_IT}), rien ne s'écrit derrière lui.</p>
 *
 * <p><b>Perf</b> : le filtrage/tri/troncature ET les {@link Text} de chaque
 * ligne sont mis en cache (voir {@link #rows()}) — reconstruits seulement
 * quand les données, la recherche, la vue, le tri ou la largeur changent,
 * jamais par frame. Les passes de rendu ne sont jamais entrelacées :
 * formes/textures → {@code draw()} → items → {@code draw()} → texte.</p>
 */
public class HdvScreen extends Screen {

    private static final Identifier TEX_LIST = Identifier.of("harbor", "textures/gui/hdv/hdv.png");
    private static final Identifier TEX_MENU = Identifier.of("harbor", "textures/gui/hdv/hdvsell.png");
    private static final Identifier TEX_PLATE = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    private static final int PLATE_W = 1194, PLATE_H = 648;

    // ── géométrie SOURCE mesurée pixel par pixel (voir javadoc) ───────────────
    private static final int IMG_H = 1960;
    private static final int LIST_W = 2950, MENU_W = 1516;
    /** écart entre les deux panneaux, en pixels SOURCE (mis à l'échelle avec eux). */
    private static final int GAP_SRC = 110;
    private static final int TOTAL_W = MENU_W + GAP_SRC + LIST_W;

    /** hdv.png : intérieur brun uni #C1782E mesuré x 327..2557, y 599..1775. */
    private static final int HDV_IL = 327, HDV_IR = 2557, HDV_IB = 1770;
    /** début du contenu : SOUS la descente du wordmark (mesurée à y≈690). */
    private static final int HDV_IT = 706;
    /** hdvsell.png : intérieur x 311..1206, bas 1770 ; wordmark jusqu'à y≈700. */
    private static final int SELL_IL = 311, SELL_IR = 1206, SELL_IB = 1762;
    private static final int SELL_IT = 716;

    // ── encres sur l'orange (mêmes valeurs que RaftScreen : même DA) ──────────
    private static final int INK = 0xFF4A2E1B;
    private static final int INK_SOFT = 0xB34A2E1B;
    private static final int PLATE_CREAM = 0xFFFFEBD4;
    private static final int PLATE_SOFT = 0xCCFFDDBC;
    private static final int CHIP_IDLE = 0x594A2E1B;
    private static final int CHIP_HOVER = 0x8C4A2E1B;
    private static final int CHIP_SEL = 0xFFFFEBD4;
    private static final int TRACK = 0x3D4A2E1B;
    private static final int THUMB = 0xCC4A2E1B;
    private static final int GREEN = 0xFF1E8A6E;
    private static final int RED = 0xFFA03224;
    private static final int GOLD = 0xFFF2B33D;
    private static final int MINE_TINT = 0x33F2B33D;

    // ── vues ──────────────────────────────────────────────────────────────────
    private static final int VIEW_ALL = 0, VIEW_MINE = 1, VIEW_BOUGHT = 2;
    private static final String[] VIEW_KEYS = {
            "harbor.ui.hdv.view.all", "harbor.ui.hdv.view.mine", "harbor.ui.hdv.view.bought"};
    private static final String[] SORT_KEYS = {
            "harbor.ui.hdv.sort.recent", "harbor.ui.hdv.sort.price_asc", "harbor.ui.hdv.sort.price_desc"};

    private MarketDataPayload data;
    private TextFieldWidget search;
    private long openedAt;
    private boolean opened;

    private int view = VIEW_ALL;
    /** -1 = toutes catégories, sinon index dans {@link Market#CATEGORIES}. */
    private int category = -1;
    private int sort = 0;
    private boolean sellMode;
    private int sellSlot = -1;
    private int askPrice = 10;

    private float scroll;
    private boolean draggingBar;
    private float dragOffset;

    public HdvScreen(MarketDataPayload data) {
        super(Text.translatable("harbor.ui.hdv.title"));
        this.data = data;
    }

    public void update(MarketDataPayload d) {
        this.data = d;
        // la donnée a changé : le cache de lignes doit repartir de zéro.
        this.cacheData = null;
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  CACHE DE LIGNES — le seul endroit qui alloue, et seulement sur changement
    // ══════════════════════════════════════════════════════════════════════════

    /** une ligne prête à peindre : plus aucun {@code getName()} par frame. */
    private static final class Row {
        int id;                 // -1 = ligne d'historique (non cliquable)
        ItemStack stack;
        int price;
        boolean mine;
        boolean affordable;
        Text name, seller, priceText;
    }

    private final List<Row> cache = new ArrayList<>();
    private Object cacheData;
    private String cacheQuery = "";
    private int cacheView = -1, cacheSort = -1, cacheCategory = -2, cacheRowW = -1;
    /** vrai si la saisie a été comprise comme un PSEUDO (et non un nom d'objet). */
    private boolean queryIsPlayer;

    /** item → catégorie du catalogue (construit une fois, jamais par frame). */
    private static Map<Item, Integer> ITEM_CAT;

    private static int categoryOf(ItemStack st) {
        if (ITEM_CAT == null) {
            ITEM_CAT = new HashMap<>();
            for (Market.Entry e : Market.CATALOG) {
                ITEM_CAT.putIfAbsent(e.stack().getItem(), e.category());
            }
        }
        Integer c = ITEM_CAT.get(st.getItem());
        return c == null ? -1 : c;
    }

    /** minuscule + accents retirés — la recherche ignore casse ET accents. */
    private static String norm(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    private List<Row> rows() {
        String q = search != null ? norm(search.getText().trim()) : "";
        if (cacheData == data && cacheView == view && cacheSort == sort
                && cacheCategory == category && cacheRowW == rowW && q.equals(cacheQuery)) {
            return cache;
        }
        cacheData = data;
        cacheView = view;
        cacheSort = sort;
        cacheCategory = category;
        cacheRowW = rowW;
        cacheQuery = q;
        cache.clear();

        if (view == VIEW_BOUGHT) {
            // historique : ni filtre catégorie ni tri prix, c'est un journal.
            for (MarketDataPayload.Purchase p : data.history()) {
                if (!q.isEmpty() && !norm(p.stack().getName().getString()).contains(q)
                        && !norm(p.seller()).contains(q)) continue;
                cache.add(build(-1, p.stack(), p.price(), false, p.seller()));
            }
            queryIsPlayer = false;
            return cache;
        }

        // ── OBJET ou JOUEUR ? Si la saisie matche un pseudo présent dans la
        // liste, on filtre par VENDEUR ; sinon on filtre par nom d'objet.
        queryIsPlayer = false;
        if (!q.isEmpty()) {
            for (MarketDataPayload.Listing l : data.listings()) {
                if (norm(l.seller()).contains(q)) { queryIsPlayer = true; break; }
            }
        }

        for (MarketDataPayload.Listing l : data.listings()) {
            if (view == VIEW_MINE && !l.mine()) continue;
            if (category >= 0 && categoryOf(l.stack()) != category) continue;
            if (!q.isEmpty()) {
                boolean hit = queryIsPlayer
                        ? norm(l.seller()).contains(q)
                        : norm(l.stack().getName().getString()).contains(q);
                if (!hit) continue;
            }
            cache.add(build(l.id(), l.stack(), l.price(), l.mine(), l.seller()));
        }
        if (sort == 1) cache.sort(Comparator.comparingInt(r -> r.price));
        else if (sort == 2) cache.sort(Comparator.comparingInt((Row r) -> r.price).reversed());
        return cache;
    }

    private Row build(int id, ItemStack st, int price, boolean mine, String seller) {
        Row r = new Row();
        r.id = id;
        r.stack = st;
        r.price = price;
        r.mine = mine;
        r.affordable = data.coinz() >= price;
        String n = st.getName().getString();
        if (st.getCount() > 1) n = "×" + st.getCount() + " " + n;
        int nameW = Math.max(24, (int) (rowW * 0.44f));
        int sellW = Math.max(20, (int) (rowW * 0.20f));
        r.name = HarborUi.t(clip(n, nameW));
        r.seller = HarborUi.t(clip(seller, sellW));
        r.priceText = HarborUi.bold(HarborUi.t(price + " " + CoinZ.SYMBOL));
        return r;
    }

    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(HarborUi.t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(HarborUi.t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  GÉOMÉTRIE (recalculée en tête de render, partagée rendu / hit-test)
    // ══════════════════════════════════════════════════════════════════════════

    private int listX, listY, listW, listH, rowW = 200, rowH = 20, sbX, sbW;
    private int mx0, my0, mx1, my1;          // intérieur du panneau MENU
    private int hx0, hy0, hx1;               // intérieur du panneau LISTE
    private int slotSize, invX, invY;

    private final int[][] zView = new int[3][4];
    private final int[][] zSort = new int[3][4];
    private final int[][] zCat = new int[Market.CATEGORIES.length + 1][4];
    private final int[][] zStep = new int[4][4];
    private final int[][] zSlot = new int[36][4];
    private final int[] zSell = new int[4];
    private final int[] zPublish = new int[4];
    private final int[] zClear = new int[4];
    private final int[] zClaim = new int[4];
    private static final int[] STEPS = {-10, -1, 1, 10};

    private static void zone(int[] z, int x, int y, int w, int h) {
        z[0] = x; z[1] = y; z[2] = x + w; z[3] = y + h;
    }

    private static boolean in(int[] z, double x, double y) {
        return z[2] > z[0] && x >= z[0] && x < z[2] && y >= z[1] && y < z[3];
    }

    private static void clear(int[] z) { z[0] = z[1] = z[2] = z[3] = 0; }

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        search = new TextFieldWidget(textRenderer, 0, 0, 60, 10, Text.literal(""));
        search.setPlaceholder(Text.translatable("harbor.ui.hdv.search_placeholder")
                .setStyle(HarborUi.FONT.withColor(0xB88A5E)));
        search.setDrawsBackground(false);
        search.setMaxLength(24);
        search.setEditableColor(0xFFEBD4);
        addDrawableChild(search);

        txBuy = HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.buy")));
        txCancel = HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.cancel")));
        wBuy = textRenderer.getWidth(txBuy) + 10;
        wCancel = textRenderer.getWidth(txCancel) + 10;

        cacheData = null;   // la largeur peut avoir changé : cache invalidé
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fondu ~150 ms)
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── échelle PARTAGÉE par les deux panneaux (même règle que Raft/Loto/Kits,
        // la largeur de référence étant la PAIRE, sinon ils se chevaucheraient). ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / TOTAL_W);
        int menuW = (int) (MENU_W * s), panelH = (int) (IMG_H * s);
        int listPW = (int) (LIST_W * s);
        int ox = (width - (int) (TOTAL_W * s)) / 2;
        int oy = (height - panelH) / 2;
        int listOx = ox + (int) ((MENU_W + GAP_SRC) * s);

        // ══ PASSE 1 : textures et formes ══════════════════════════════════════
        ctx.drawTexture(TEX_MENU, ox, oy, menuW, panelH, 0, 0, MENU_W, IMG_H, MENU_W, IMG_H);
        ctx.drawTexture(TEX_LIST, listOx, oy, listPW, panelH, 0, 0, LIST_W, IMG_H, LIST_W, IMG_H);

        mx0 = ox + (int) (SELL_IL * s); mx1 = ox + (int) (SELL_IR * s);
        my0 = oy + (int) (SELL_IT * s); my1 = oy + (int) (SELL_IB * s);
        hx0 = listOx + (int) (HDV_IL * s); hx1 = listOx + (int) (HDV_IR * s);
        hy0 = oy + (int) (HDV_IT * s);
        int hy1 = oy + (int) (HDV_IB * s);

        // en-tête de la liste : champ de recherche + tris
        int headH = 16;
        int searchW = MathHelper.clamp((hx1 - hx0) / 3, 60, 190);
        HarborShaders.rrect(ctx, hx0, hy0, searchW, headH, headH / 2f, CHIP_IDLE);
        zone(zClear, hx0 + searchW - 14, hy0, 14, headH);
        if (search.getText().isEmpty()) clear(zClear);
        // le champ est repositionné À CHAQUE frame : la géométrie dépend de la
        // résolution et de l'échelle GUI, qui peuvent changer sans passer par init().
        search.setX(hx0 + 14);
        search.setY(hy0 + (headH - 8) / 2);
        search.setWidth(Math.max(10, searchW - 30));

        int bx = hx0 + searchW + 6;
        for (int i = 0; i < 3; i++) {
            int bw = textRenderer.getWidth(HarborUi.t(HarborUi.tr(SORT_KEYS[i]))) + 12;
            boolean hov = HarborLayout.hit(mouseX, mouseY, bx, hy0, bw, headH);
            HarborShaders.rrect(ctx, bx, hy0, bw, headH, headH / 2f,
                    sort == i ? CHIP_SEL : hov ? CHIP_HOVER : CHIP_IDLE);
            zone(zSort[i], bx, hy0, bw, headH);
            bx += bw + 4;
        }

        // ── zone de liste : bornes STRICTES du défilement ──
        listX = hx0;
        listY = hy0 + headH + 5;
        listW = hx1 - hx0;
        listH = Math.max(0, hy1 - listY);
        sbW = 5;
        sbX = listX + listW - sbW;
        List<Row> list = rows();
        int total = list.size() * rowH;
        boolean bar = total > listH && listH > 0;
        rowW = listW - (bar ? sbW + 4 : 0);
        if (rowW != cacheRowW) { list = rows(); total = list.size() * rowH; }

        float maxScroll = Math.max(0f, total - listH);
        scroll = MathHelper.clamp(scroll, 0f, maxScroll);

        int first = listH <= 0 ? 0 : Math.max(0, (int) (scroll / rowH));
        int last = listH <= 0 ? -1 : Math.min(list.size() - 1, (int) ((scroll + listH) / rowH));
        int hoverRow = rowAt(mouseX, mouseY, list.size());

        // fond creusé de la liste (hors scissor : c'est le contenant, pas le contenu)
        HarborShaders.rrect(ctx, listX, listY, listW, listH, 6, 0x2E4A2E1B);

        if (listH > 0) {
            ctx.enableScissor(listX, listY, listX + listW, listY + listH);
            for (int i = first; i <= last; i++) {
                Row r = list.get(i);
                int ry = listY - (int) scroll + i * rowH;
                boolean hov = i == hoverRow;
                ctx.drawTexture(TEX_PLATE, listX, ry, rowW, rowH - 2,
                        0, 0, PLATE_W, PLATE_H, PLATE_W, PLATE_H);
                if (r.mine) HarborShaders.rrect(ctx, listX, ry, rowW, rowH - 2, 5, MINE_TINT);
                if (hov) HarborShaders.rrect(ctx, listX, ry, rowW, rowH - 2, 5, 0x26FFE0BF);
                if (r.id >= 0) {
                    int bw = actionW(r);
                    int abx = listX + rowW - bw - 3;
                    boolean canAct = r.mine || r.affordable;
                    boolean abh = canAct && HarborLayout.hit(mouseX, mouseY, abx, ry + 2, bw, rowH - 6);
                    HarborShaders.rrect(ctx, abx, ry + 2, bw, rowH - 6, (rowH - 6) / 2f,
                            !canAct ? 0x66504438 : r.mine ? RED : abh ? 0xFF2ABF9C : GREEN);
                }
            }
            ctx.disableScissor();
        }

        // barre de défilement : piste + curseur PROPORTIONNEL (absente si inutile)
        if (bar) {
            HarborShaders.rrect(ctx, sbX, listY, sbW, listH, sbW / 2f, TRACK);
            int th = Math.max(14, (int) ((long) listH * listH / total));
            int ty = listY + (maxScroll <= 0 ? 0 : (int) ((listH - th) * (scroll / maxScroll)));
            HarborShaders.rrect(ctx, sbX, ty, sbW, th, sbW / 2f, THUMB);
        }

        layoutMenu(ctx, mouseX, mouseY);

        // ── flush : aucune forme ne doit encore être en vol quand on peint les items
        ctx.draw();

        // ══ PASSE 2 : items (icônes d'annonces + inventaire) ═══════════════════
        if (listH > 0) {
            ctx.enableScissor(listX, listY, listX + listW, listY + listH);
            for (int i = first; i <= last; i++) {
                int ry = listY - (int) scroll + i * rowH;
                ctx.drawItem(list.get(i).stack, listX + 3, ry + (rowH - 2 - 16) / 2);
            }
            ctx.disableScissor();
        }
        if (sellMode) drawInventoryItems(ctx);
        ctx.draw();

        // ══ PASSE 3 : texte ═══════════════════════════════════════════════════
        HarborLayout.left(ctx, textRenderer, HarborUi.t("🔍"), hx0 + 4, hy0, headH, INK_SOFT);
        if (zClear[2] > zClear[0]) {
            HarborLayout.label(ctx, textRenderer, HarborUi.t("✕"),
                    zClear[0], zClear[1], zClear[2] - zClear[0], headH, INK);
        }
        for (int i = 0; i < 3; i++) {
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(HarborUi.t(HarborUi.tr(SORT_KEYS[i]))),
                    zSort[i][0], zSort[i][1], zSort[i][2] - zSort[i][0], headH,
                    sort == i ? INK : PLATE_CREAM);
        }

        if (listH > 0) {
            ctx.enableScissor(listX, listY, listX + listW, listY + listH);
            if (list.isEmpty()) {
                HarborLayout.left(ctx, textRenderer,
                        HarborUi.t(HarborUi.tr(data.listings().isEmpty() && view == VIEW_ALL
                                ? "harbor.ui.hdv.empty" : "harbor.ui.hdv.no_result")),
                        listX + 8, listY + 4, rowH, INK_SOFT);
            }
            int sellerX = listX + 24 + Math.max(24, (int) (rowW * 0.44f)) + 6;
            for (int i = first; i <= last; i++) {
                Row r = list.get(i);
                int ry = listY - (int) scroll + i * rowH;
                int bw = r.id >= 0 ? actionW(r) + 6 : 0;
                HarborLayout.left(ctx, textRenderer, r.name, listX + 24, ry, rowH - 2,
                        r.mine ? GOLD : PLATE_CREAM);
                HarborLayout.left(ctx, textRenderer, r.seller, sellerX, ry, rowH - 2, PLATE_SOFT);
                HarborLayout.right(ctx, textRenderer, r.priceText,
                        listX + rowW - bw - 4, ry, rowH - 2,
                        r.id < 0 || r.affordable || r.mine ? GOLD : 0xFFB0483A);
                if (r.id >= 0) {
                    int abx = listX + rowW - actionW(r) - 3;
                    HarborLayout.label(ctx, textRenderer, actionText(r),
                            abx, ry + 2, actionW(r), rowH - 6,
                            r.mine || r.affordable ? 0xFFFDF6EC : 0x99EFDCC4);
                }
            }
            ctx.disableScissor();
        }

        drawMenuText(ctx, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // infobulle vanilla (au-dessus de tout, hors passes)
        if (hoverRow >= 0 && mouseX < listX + 24) {
            ctx.drawItemTooltip(textRenderer, list.get(hoverRow).stack, mouseX, mouseY);
        } else if (sellMode) {
            int sl = slotAt(mouseX, mouseY);
            if (sl >= 0) {
                ItemStack st = invStack(sl);
                if (!st.isEmpty()) ctx.drawItemTooltip(textRenderer, st, mouseX, mouseY);
            }
        }
    }

    // libellés du bouton de ligne : construits UNE fois (init + chaque resize),
    // jamais dans la boucle des lignes visibles — c'était la seule allocation
    // qui restait par frame et par ligne.
    private Text txBuy, txCancel;
    private int wBuy, wCancel;

    private Text actionText(Row r) { return r.mine ? txCancel : txBuy; }

    private int actionW(Row r) { return r.mine ? wCancel : wBuy; }

    /** index de ligne sous le curseur, ou -1. Borné à la fenêtre visible. */
    private int rowAt(double mouseX, double mouseY, int size) {
        if (listH <= 0 || mouseX < listX || mouseX >= listX + rowW
                || mouseY < listY || mouseY >= listY + listH) return -1;
        int i = (int) ((mouseY - listY + scroll) / rowH);
        return i >= 0 && i < size ? i : -1;
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  PANNEAU MENU (hdvsell.png)
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Passe FORMES du menu ; remplit aussi toutes les zones de hit-test.
     *
     * <p>Le bas est ANCRÉ (bascule vendre/retour, puis réclamation), le haut
     * est empilé, et le formulaire de vente se cale ENTRE les deux en partant
     * du bas. C'est la seule façon de garantir qu'il ne déborde pas du cadre
     * quand l'échelle GUI monte : la taille des cases d'inventaire s'adapte à
     * la place réellement disponible plutôt que l'inverse.</p>
     */
    private void layoutMenu(DrawContext ctx, int mouseX, int mouseY) {
        int x = mx0, w = mx1 - mx0;
        int y = my0 + 16;                     // sous la pastille de solde
        int bh = 15, gap = 3;

        for (int i = 0; i < 3; i++) {
            boolean sel = view == i;
            boolean hov = HarborLayout.hit(mouseX, mouseY, x, y, w, bh);
            HarborShaders.rrect(ctx, x, y, w, bh, bh / 2f,
                    sel ? CHIP_SEL : hov ? CHIP_HOVER : CHIP_IDLE);
            zone(zView[i], x, y, w, bh);
            y += bh + gap;
        }
        y += 4;

        // ── ancres du bas ──
        int by = my1 - 18;                                    // bascule vendre/retour
        boolean hovSell = HarborLayout.hit(mouseX, mouseY, x, by, w, 18);
        HarborShaders.rrect(ctx, x, by, w, 18, 9, hovSell ? 0xFFD98A2B : 0xFFB4711F);
        zone(zSell, x, by, w, 18);

        int bottom = by - 4;
        if (data.credits() > 0) {
            int cy = by - 20;
            boolean hovClaim = HarborLayout.hit(mouseX, mouseY, x, cy, w, 16);
            HarborShaders.rrect(ctx, x, cy, w, 16, 8, hovClaim ? 0xFFF2C862 : GOLD);
            zone(zClaim, x, cy, w, 16);
            bottom = cy - 4;
        } else {
            clear(zClaim);
        }

        if (!sellMode) {
            y += 11;                          // titre « CATÉGORIES »
            int cw = (w - 4) / 2;
            int catRows = (zCat.length + 1) / 2;
            int ch = MathHelper.clamp((bottom - y) / catRows - 3, 9, 14);
            for (int i = 0; i < zCat.length; i++) {
                int cx = x + (i % 2) * (cw + 4);
                int cy = y + (i / 2) * (ch + 3);
                boolean sel = category == i - 1;
                boolean hov = HarborLayout.hit(mouseX, mouseY, cx, cy, cw, ch);
                HarborShaders.rrect(ctx, cx, cy, cw, ch, ch / 2f,
                        sel ? CHIP_SEL : hov ? CHIP_HOVER : CHIP_IDLE);
                zone(zCat[i], cx, cy, cw, ch);
            }
            for (int[] z : zSlot) clear(z);
            for (int[] z : zStep) clear(z);
            clear(zPublish);
            return;
        }

        for (int[] z : zCat) clear(z);
        // ── formulaire de vente, calé DEPUIS LE BAS ──
        int py = bottom - 18;                                 // PUBLIER
        boolean ready = sellSlot >= 0 && !invStack(sellSlot).isEmpty();
        boolean hovPub = ready && HarborLayout.hit(mouseX, mouseY, x, py, w, 18);
        HarborShaders.rrect(ctx, x, py, w, 18, 9,
                !ready ? 0x66504438 : hovPub ? 0xFF2ABF9C : GREEN);
        zone(zPublish, x, py, w, 18);

        int sh = 14, sy0 = py - 4 - sh;                        // −10 −1 +1 +10
        int sw = (w - 6) / 4;
        for (int i = 0; i < 4; i++) {
            int sx = x + i * (sw + 2);
            boolean hov = HarborLayout.hit(mouseX, mouseY, sx, sy0, sw, sh);
            HarborShaders.rrect(ctx, sx, sy0, sw, sh, sh / 2f, hov ? CHIP_HOVER : CHIP_IDLE);
            zone(zStep[i], sx, sy0, sw, sh);
        }

        // grille d'inventaire : entre le titre et la ligne « objet choisi »
        int gridTop = y + 11;
        int gridBottom = sy0 - 11;
        slotSize = MathHelper.clamp(Math.min(w / 9, (gridBottom - gridTop) / 4), 8, 18);
        invX = x + (w - slotSize * 9) / 2;
        invY = gridTop;
        for (int i = 0; i < 36; i++) {
            int sx = invX + (i % 9) * slotSize, sy = invY + (i / 9) * slotSize;
            boolean sel = sellSlot == i;
            boolean hov = HarborLayout.hit(mouseX, mouseY, sx, sy, slotSize, slotSize);
            HarborShaders.rrect(ctx, sx + 1, sy + 1, slotSize - 2, slotSize - 2, 3,
                    sel ? 0xCCFFEBD4 : hov ? CHIP_HOVER : CHIP_IDLE);
            zone(zSlot[i], sx, sy, slotSize, slotSize);
        }
    }

    /** passe TEXTE du menu (aucune forme, aucun item : les passes ne se mêlent pas). */
    private void drawMenuText(DrawContext ctx, int mouseX, int mouseY) {
        int x = mx0, w = mx1 - mx0;
        HarborLayout.left(ctx, textRenderer,
                HarborUi.bold(HarborUi.t(CoinZ.SYMBOL + " " + CoinZ.format(data.coinz()))),
                x, my0, 14, INK);

        for (int i = 0; i < 3; i++) {
            HarborLayout.label(ctx, textRenderer, HarborUi.bold(HarborUi.t(HarborUi.tr(VIEW_KEYS[i]))),
                    zView[i][0], zView[i][1], w, zView[i][3] - zView[i][1],
                    view == i ? INK : PLATE_CREAM);
        }

        if (!sellMode) {
            int ty = zCat[0][1] - 11;
            ctx.drawText(textRenderer, HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.categories"))),
                    x, ty, INK, false);
            for (int i = 0; i < zCat.length; i++) {
                String lbl = i == 0 ? HarborUi.tr("harbor.ui.hdv.cat.all") : Market.CATEGORIES[i - 1];
                HarborLayout.label(ctx, textRenderer,
                        HarborUi.t(clip(lbl, zCat[i][2] - zCat[i][0] - 6)),
                        zCat[i][0], zCat[i][1], zCat[i][2] - zCat[i][0], zCat[i][3] - zCat[i][1],
                        category == i - 1 ? INK : PLATE_CREAM);
            }
        } else {
            ctx.drawText(textRenderer, HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.sell_title"))),
                    x, invY - 11, INK, false);
            ItemStack sel = sellSlot >= 0 ? invStack(sellSlot) : ItemStack.EMPTY;
            String pick = sel.isEmpty()
                    ? HarborUi.tr("harbor.ui.hdv.pick_item")
                    : clip(sel.getName().getString(), w - 4);
            ctx.drawText(textRenderer, HarborUi.t(pick), x, zStep[0][1] - 10,
                    sel.isEmpty() ? INK_SOFT : INK, false);
            String[] lbl = {"−10", "−1", "+1", "+10"};
            for (int i = 0; i < 4; i++) {
                HarborLayout.label(ctx, textRenderer, HarborUi.t(lbl[i]),
                        zStep[i][0], zStep[i][1], zStep[i][2] - zStep[i][0],
                        zStep[i][3] - zStep[i][1], PLATE_CREAM);
            }
            HarborLayout.label(ctx, textRenderer,
                    HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.publish", askPrice + " " + CoinZ.SYMBOL))),
                    zPublish[0], zPublish[1], w, 18,
                    sellSlot >= 0 && !invStack(sellSlot).isEmpty() ? 0xFFFDF6EC : 0x99EFDCC4);
        }

        if (zClaim[2] > zClaim[0]) {
            HarborLayout.label(ctx, textRenderer,
                    HarborUi.bold(HarborUi.t(HarborUi.tr("harbor.ui.hdv.claim", data.credits()))),
                    zClaim[0], zClaim[1], w, 16, INK);
        }
        HarborLayout.label(ctx, textRenderer,
                HarborUi.bold(HarborUi.t(HarborUi.tr(sellMode ? "harbor.ui.hdv.back" : "harbor.ui.hdv.sell_cta"))),
                zSell[0], zSell[1], w, 18, 0xFFFDF6EC);

        // état de la recherche : objet ou joueur (le joueur doit voir la différence).
        // Posé à DROITE de la bande d'en-tête — jamais dans l'interstice de 5 px
        // qui la sépare de la liste, où il chevaucherait la première ligne.
        if (search != null && !search.getText().trim().isEmpty()) {
            HarborLayout.right(ctx, textRenderer,
                    HarborUi.t(HarborUi.tr(queryIsPlayer
                            ? "harbor.ui.hdv.match_player" : "harbor.ui.hdv.match_item")),
                    hx1, hy0, 16, INK_SOFT);
        }
    }

    // ── inventaire du joueur : 9..35 (sac) puis 0..8 (barre) ───────────────────
    private ItemStack invStack(int i) {
        if (client == null || client.player == null || i < 0 || i >= 36) return ItemStack.EMPTY;
        return client.player.getInventory().getStack(invSlot(i));
    }

    private static int invSlot(int i) { return i < 27 ? i + 9 : i - 27; }

    private int slotAt(double mouseX, double mouseY) {
        if (!sellMode) return -1;
        for (int i = 0; i < 36; i++) if (in(zSlot[i], mouseX, mouseY)) return i;
        return -1;
    }

    private void drawInventoryItems(DrawContext ctx) {
        int off = (slotSize - 16) / 2;
        for (int i = 0; i < 36; i++) {
            ItemStack st = invStack(i);
            if (st.isEmpty()) continue;
            ctx.drawItem(st, zSlot[i][0] + off, zSlot[i][1] + off);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    //  INTERACTIONS
    // ══════════════════════════════════════════════════════════════════════════

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // barre de défilement (saisie du curseur)
        List<Row> list = rows();
        int total = list.size() * rowH;
        if (total > listH && mx >= sbX && mx < sbX + sbW && my >= listY && my < listY + listH) {
            int th = Math.max(14, (int) ((long) listH * listH / total));
            float maxScroll = total - listH;
            int ty = listY + (int) ((listH - th) * (scroll / Math.max(1f, maxScroll)));
            draggingBar = true;
            dragOffset = (my >= ty && my < ty + th) ? (float) (my - ty) : th / 2f;
            setScrollFromBar(my, th, maxScroll);
            return true;
        }

        if (in(zClear, mx, my)) {
            search.setText("");
            scroll = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.4f);
            return true;
        }
        for (int i = 0; i < 3; i++) {
            if (in(zSort[i], mx, my)) {
                sort = i; scroll = 0;
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
                return true;
            }
            if (in(zView[i], mx, my)) {
                view = i; scroll = 0;
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
                return true;
            }
        }
        for (int i = 0; i < zCat.length; i++) {
            if (in(zCat[i], mx, my)) {
                category = i - 1; scroll = 0;
                sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                return true;
            }
        }
        if (in(zSell, mx, my)) {
            sellMode = !sellMode;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, sellMode ? 1.2f : 0.9f);
            return true;
        }
        if (in(zClaim, mx, my)) {
            ClientPlayNetworking.send(new MarketActionPayload((byte) 4, 0, 0));
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.0f);
            return true;
        }
        if (sellMode) {
            int sl = slotAt(mx, my);
            if (sl >= 0) {
                sellSlot = invStack(sl).isEmpty() ? -1 : sl;
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                return true;
            }
            for (int i = 0; i < 4; i++) {
                if (in(zStep[i], mx, my)) {
                    askPrice = MathHelper.clamp(askPrice + STEPS[i], 1, 999);
                    sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.6f);
                    return true;
                }
            }
            if (in(zPublish, mx, my) && sellSlot >= 0 && !invStack(sellSlot).isEmpty()) {
                ClientPlayNetworking.send(new MarketActionPayload((byte) 5, invSlot(sellSlot), askPrice));
                sellSlot = -1;
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                return true;
            }
        }

        // ligne d'annonce : seul le bouton d'action déclenche l'achat/le retrait
        int r = rowAt(mx, my, list.size());
        if (r >= 0) {
            Row row = list.get(r);
            if (row.id >= 0 && (row.mine || row.affordable)) {
                int bw = actionW(row);
                int abx = listX + rowW - bw - 3;
                int ry = listY - (int) scroll + r * rowH;
                if (mx >= abx && mx < abx + bw && my >= ry + 2 && my < ry + rowH - 4) {
                    ClientPlayNetworking.send(new MarketActionPayload((byte) 2, row.id, 0));
                    sfx(row.mine ? gg.echelon.harbor.HarborSounds.UI_CLICK
                            : gg.echelon.harbor.HarborSounds.UI_REWARD, 1.2f);
                    return true;
                }
            }
            return true;   // clic absorbé par la liste
        }
        return super.mouseClicked(mx, my, button);
    }

    private void setScrollFromBar(double my, int th, float maxScroll) {
        if (listH <= th) return;
        float f = (float) ((my - dragOffset - listY) / (listH - th));
        scroll = MathHelper.clamp(f, 0f, 1f) * maxScroll;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            int total = rows().size() * rowH;
            if (total > listH) {
                int th = Math.max(14, (int) ((long) listH * listH / total));
                setScrollFromBar(my, th, total - listH);
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        draggingBar = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        int total = rows().size() * rowH;
        float max = Math.max(0f, total - listH);
        scroll = MathHelper.clamp(scroll - (float) vy * rowH * 1.5f, 0f, max);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        // le champ de recherche a la priorité : sans ça, « E » fermerait l'écran
        if (search != null && search.isFocused() && key != 256) {
            scroll = 0;
            return search.keyPressed(key, scancode, mods) || super.keyPressed(key, scancode, mods);
        }
        return super.keyPressed(key, scancode, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (search != null && search.isFocused()) {
            scroll = 0;
            return search.charTyped(c, mods);
        }
        return super.charTyped(c, mods);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
