package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborSounds;
import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.game.Shop;
import gg.echelon.harbor.network.ShopActionPayload;
import gg.echelon.harbor.network.ShopDataPayload;
import gg.echelon.harbor.network.ShopResultPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.bold;
import static gg.echelon.harbor.client.HarborUi.t;

/**
 * BOUTIQUE DU SERVEUR ({@code /shop}) — écran client. Même exception DA que
 * {@code RaftScreen}/{@code LotoScreen} : le panneau est un PNG dessiné par la
 * direction ({@code textures/gui/shop/shop.png}), les plaques de contenu sont
 * {@code gui/harbor/shadow.png}, tout le reste (textes, boutons, pastilles)
 * reste sur le kit HarborUi/HarborShaders.
 *
 * <h2>Trois vues</h2>
 * <ol>
 *   <li>MENU : les catégories (Shop.CATEGORIES) en grandes tuiles ;</li>
 *   <li>CATÉGORIE : la grille scrollable des articles, clippée au scissor ;</li>
 *   <li>QUANTITÉ : fenêtre modale (champ éditable + raccourcis + totaux).</li>
 * </ol>
 *
 * <h2>Règle du wordmark</h2>
 * Le mot « SHOP » est <b>cuit dans le PNG</b> et dépasse en haut. Le panneau
 * entier est mis à l'échelle pour tenir dans 84 % de la hauteur, donc le
 * wordmark n'est jamais coupé ; et la bande {@code Y 599..690} (mesurée : les
 * pointes descendent jusqu'à 666) reste VIDE sur {@code X 990..1920}. Les deux
 * marges de cette bande (solde à droite, retour à gauche) sont utilisables.
 *
 * <h2>Zéro allocation par frame</h2>
 * Tous les {@link Text} (noms, prix, totaux, soldes) sont construits une fois
 * et mémorisés ; ils ne sont reconstruits que lorsque leur valeur change
 * (réception du catalogue, changement de quantité, réponse du serveur) ou que
 * la largeur de case change (redimensionnement).
 */
public class ShopScreen extends Screen {

    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/shop/shop.png");
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    // ── géométrie MESURÉE du PNG (2950×1960) ────────────────────────────
    private static final int IMG_W = 2950, IMG_H = 1960;
    /** zone intérieure brun clair (RGB 186,138,98). */
    private static final float INT_L = 327, INT_R = 2577, INT_T = 599, INT_B = 1799;
    /** bas de la bande couverte par le wordmark (pointes mesurées à Y = 666). */
    private static final float LOGO_BAND_B = 692;
    /** emprise horizontale du wordmark (mesurée 1011..1895, marge incluse). */
    private static final float LOGO_L = 985, LOGO_R = 1925;

    // ── encres sur le brun clair ────────────────────────────────────────
    private static final int INK = 0xFF3A2415;
    private static final int INK_SOFT = 0xBB3A2415;
    private static final int PLATE_CREAM = 0xFFFFEBD4;
    private static final int PLATE_SOFT = 0xCCE7C7A4;
    private static final int PLATE_DIM = 0x66FFEBD4;
    private static final int GOLD = 0xFFFFD060;
    private static final int BUY_C = 0xFFFFBE86;      // prix d'achat
    private static final int SELL_C = 0xFF8FE0B0;     // prix de vente
    private static final int HOVER = 0x33FFE8CC;
    private static final int MODAL_BG = 0xF2140E07;
    private static final int MODAL_EDGE = 0xFFC08A3E;
    private static final int BTN_OCRE = 0xFFB37E36;
    private static final int BTN_OCRE_HOT = 0xFFD9A052;
    private static final int BTN_OFF = 0x662A2018;
    private static final int BTN_GREEN = 0xFF2E7D52;
    private static final int BTN_GREEN_HOT = 0xFF3EA36B;
    private static final int BTN_RED = 0xFF9C4433;
    private static final int BTN_RED_HOT = 0xFFC25845;

    // ── libellés FIXES : construits une fois pour toutes (zéro alloc/frame) ──
    private static final int[] DELTAS = {-64, -8, -1, 1, 8, 64};
    private static final Text[] T_DELTA = {t("−64"), t("−8"), t("−1"), t("+1"), t("+8"), t("+64")};
    private static final Text[] T_SHORTCUT = {t("1 STACK"), t("MAX ACHAT"), t("MAX VENTE")};
    private static final Text T_BACK = bold(t("‹ RETOUR"));
    private static final Text T_CLOSE = t("✕");
    private static final Text T_BUY = bold(t("ACHETER"));
    private static final Text T_SELL = bold(t("VENDRE"));

    // ══════════════════════════════════════════════════════════════════
    //  état
    // ══════════════════════════════════════════════════════════════════
    private ShopDataPayload data;
    private long balance;

    /** un article prêt à l'affichage — tout est pré-calculé, rien par frame. */
    private static final class Row {
        int index;            // index dans le catalogue serveur (= id réseau)
        ItemStack stack;      // pile de 1, pour drawItem + tooltip vanilla
        Text name;            // nom vanilla à la fonte Harbor
        Text clipped;         // nom tronqué à la largeur de case courante
        Text buy, sell;       // « 24 ⛃ » / « 11 ⛃ »
        int buyP, sellP;
        int maxStack;
    }

    private Row[] rows = new Row[0];
    private final List<List<Row>> byCat = new ArrayList<>();
    private final Text[] catName = new Text[Shop.CATEGORIES.length];
    private final Text[] catCount = new Text[Shop.CATEGORIES.length];
    private final ItemStack[] catIcon = new ItemStack[Shop.CATEGORIES.length];

    /** -1 = menu des catégories, 0..n-1 = grille d'une catégorie. */
    private int view = -1;
    private float scroll, scrollTarget;
    private int cachedCellW = -1;

    // ── modale de quantité ──────────────────────────────────────────────
    private Row modal;
    private int qty = 1;
    private int owned;                 // possession réelle (recomptée à l'ouverture)
    private int roomFor;               // place en inventaire pour cet objet
    private TextFieldWidget qtyField;
    private boolean syncingField;      // garde anti-récursion sur setText
    private Text tTotalBuy, tTotalSell, tAfterBuy, tAfterSell, tOwned, tUnit;
    private Text tBalance;

    private long openedAt;
    private boolean opened;
    private ItemStack tooltipStack;

    public ShopScreen(ShopDataPayload d) {
        super(Text.literal("Shop"));
        apply(d);
    }

    // ══════════════════════════════════════════════════════════════════
    //  données
    // ══════════════════════════════════════════════════════════════════
    /** catalogue complet : reçu UNE fois à l'ouverture. */
    public void apply(ShopDataPayload d) {
        this.data = d;
        this.balance = d.balance();
        this.tBalance = null;

        List<ShopDataPayload.Line> lines = d.lines();
        rows = new Row[lines.size()];
        byCat.clear();
        for (int i = 0; i < Shop.CATEGORIES.length; i++) byCat.add(new ArrayList<>());

        for (int i = 0; i < lines.size(); i++) {
            ShopDataPayload.Line l = lines.get(i);
            Item item = Registries.ITEM.get(Identifier.of(l.itemId()));
            Row r = new Row();
            r.index = i;
            r.stack = new ItemStack(item);
            r.name = r.stack.getName().copy().setStyle(HarborUi.FONT);
            r.buyP = l.buy();
            r.sellP = l.sell();
            r.maxStack = Math.max(1, item.getMaxCount());
            r.buy = t(Gold.format(l.buy()) + " " + Gold.SYMBOL);
            r.sell = t(Gold.format(l.sell()) + " " + Gold.SYMBOL);
            rows[i] = r;
            int c = l.cat();
            if (c >= 0 && c < byCat.size()) byCat.get(c).add(r);
        }
        cachedCellW = -1;   // force la reconstruction des noms tronqués

        // DÉSYNC : la modale pointait sur une Row de l'ANCIEN catalogue — si le
        // serveur re-pousse un ShopDataPayload pendant qu'elle est ouverte, son
        // index/prix devenaient périmés (achat d'un AUTRE article au clic). On la
        // re-mappe sur la ligne fraîche au même index si c'est le même item,
        // sinon on la ferme.
        if (modal != null) {
            Row fresh = modal.index >= 0 && modal.index < rows.length ? rows[modal.index] : null;
            modal = (fresh != null && fresh.stack.getItem() == modal.stack.getItem()) ? fresh : null;
            if (modal != null) { recount(); markTotalsDirty(); }
        }

        for (int c = 0; c < Shop.CATEGORIES.length; c++) {
            List<Row> list = byCat.get(c);
            catName[c] = bold(t(Shop.CATEGORIES[c]));
            catCount[c] = t(list.size() + " article" + (list.size() > 1 ? "s" : ""));
            catIcon[c] = list.isEmpty() ? ItemStack.EMPTY : list.get(0).stack;
        }
    }

    /** réponse serveur : le solde qui fait autorité + l'issue de l'opération. */
    public void onResult(ShopResultPayload p) {
        this.balance = p.balance();
        this.tBalance = null;
        switch (p.code()) {
            case ShopResultPayload.OK_BUY -> sfx(HarborSounds.UI_REWARD, 1.15f);
            case ShopResultPayload.OK_SELL -> sfx(HarborSounds.UI_REWARD, 0.95f);
            default -> sfx(HarborSounds.UI_CLICK, 0.6f);
        }
        if (modal != null) { recount(); markTotalsDirty(); }
    }

    // ══════════════════════════════════════════════════════════════════
    //  cycle de vie
    // ══════════════════════════════════════════════════════════════════
    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) { opened = true; sfx(HarborSounds.UI_FOLDER_OPEN, 1.0f); }

        qtyField = new TextFieldWidget(textRenderer, 0, 0, 60, 10, Text.literal(""));
        qtyField.setDrawsBackground(false);
        qtyField.setMaxLength(5);
        qtyField.setEditableColor(0xFFEBD4);
        qtyField.setText(Integer.toString(qty));
        qtyField.setChangedListener(this::onFieldChanged);
        qtyField.visible = modal != null;
        addDrawableChild(qtyField);
        cachedCellW = -1;
    }

    private void onFieldChanged(String s) {
        if (syncingField) return;
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9' && digits.length() < 5) digits.append(c);
        }
        if (!digits.toString().equals(s)) { syncingField = true; qtyField.setText(digits.toString()); syncingField = false; }
        int v = digits.length() == 0 ? 0 : Integer.parseInt(digits.toString());
        setQty(v, false);
    }

    private void setQty(int v, boolean pushToField) {
        int clamped = MathHelper.clamp(v, 0, Shop.MAX_QTY);
        if (clamped == qty && !pushToField) return;
        qty = clamped;
        if (pushToField && qtyField != null) {
            syncingField = true;
            qtyField.setText(Integer.toString(qty));
            syncingField = false;
        }
        markTotalsDirty();
    }

    private void markTotalsDirty() { tTotalBuy = null; }

    // ══════════════════════════════════════════════════════════════════
    //  rendu
    // ══════════════════════════════════════════════════════════════════
    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : le layer sombre est peint en tête de render() (fondu ~150 ms)
    }

    // zones cliquables, recalculées chaque frame : {x0, y0, x1, y1, data}
    private final List<int[]> catZones = new ArrayList<>();
    private final List<int[]> itemZones = new ArrayList<>();
    private final List<int[]> modalZones = new ArrayList<>();
    private int[] backZone;
    private int[] modalRect;
    private int[] gridRect;
    private int gridContentH;

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();
        tooltipStack = null;
        catZones.clear();
        itemZones.clear();
        modalZones.clear();
        backZone = null;
        modalRect = null;
        gridRect = null;

        // ── layer sombre progressif (identique à Loto/Raft) ──
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau : MÊME règle d'échelle que RaftScreen/LotoScreen ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (height - dh) / 2;
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        int ix = dx + (int) (INT_L * s), iy = dy + (int) (INT_T * s);
        int iw = (int) ((INT_R - INT_L) * s), ih = (int) ((INT_B - INT_T) * s);
        int pad = Math.max(4, iw / 60);

        // bande du wordmark : interdite au centre, libre sur les deux marges
        int bandH = Math.max(12, (int) ((LOGO_BAND_B - INT_T) * s));
        int bandL = dx + (int) (LOGO_L * s);
        int bandR = dx + (int) (LOGO_R * s);
        int contentY = iy + bandH;
        int contentH = ih - bandH - pad;
        int contentX = ix + pad, contentW = iw - pad * 2;

        // ── marge GAUCHE de la bande : bouton retour (vue catégorie) ──
        if (view >= 0) {
            int bw = Math.min(bandL - ix - 4, 54), bh = Math.min(bandH - 2, 13);
            int bx = ix + 2, by = iy + (bandH - bh) / 2;
            boolean hov = HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
            HarborShaders.rrect(ctx, bx, by, bw, bh, bh / 2f, hov ? 0x66FFE8CC : 0x333A2415);
            backZone = new int[]{bx, by, bx + bw, by + bh, 0};
        }

        // ── contenu ──
        if (view < 0) renderMenu(ctx, mouseX, mouseY, contentX, contentY, contentW, contentH);
        else renderCategory(ctx, mouseX, mouseY, contentX, contentY, contentW, contentH);

        // ── modale par-dessus tout le panneau ──
        if (modal != null) renderModal(ctx, mouseX, mouseY, ix, iy, iw, ih);

        // ── passe texte des chromes (bande + retour) ──
        ctx.draw();
        if (tBalance == null) tBalance = bold(t(Gold.SYMBOL + " " + Gold.format(balance)));
        HarborLayout.right(ctx, textRenderer, tBalance, ix + iw - 2, iy, bandH, GOLD);
        if (backZone != null) {
            HarborLayout.label(ctx, textRenderer, T_BACK,
                    backZone[0], backZone[1], backZone[2] - backZone[0], backZone[3] - backZone[1], PLATE_CREAM);
        }
        if (view >= 0) {
            // titre de catégorie : à gauche du wordmark s'il reste la place, sinon sous la bande
            HarborLayout.left(ctx, textRenderer, catName[view], backZone == null ? ix + 2
                    : backZone[2] + 6, iy, bandH, INK);
        }

        // widgets vanilla (le champ de quantité) : au-dessus de la modale
        super.render(ctx, mouseX, mouseY, delta);

        // ── infobulle vanilla de l'objet survolé : tout à la fin, hors scissor ──
        if (tooltipStack != null && !tooltipStack.isEmpty()) {
            ctx.drawItemTooltip(textRenderer, tooltipStack, mouseX, mouseY);
        }
    }

    // ── VUE 1 : menu des catégories (piloté par Shop.CATEGORIES) ────────
    private void renderMenu(DrawContext ctx, int mx, int my, int cx, int cy, int cw, int chh) {
        final int n = Shop.CATEGORIES.length;
        int gap = Math.max(3, cw / 90);
        int tw = (cw - gap * (n - 1)) / n;
        int th = Math.min(chh, (int) (tw * 1.45f));
        int ty = cy + (chh - th) / 2;
        boolean blocked = modal != null;

        // PASSE 1 : plaques
        for (int i = 0; i < n; i++) {
            int tx = cx + i * (tw + gap);
            plate(ctx, tx, ty, tw, th);
            boolean hov = !blocked && HarborLayout.hit(mx, my, tx, ty, tw, th);
            if (hov) HarborShaders.rrect(ctx, tx + 2, ty + 2, tw - 4, th - 4, 8, HOVER);
            catZones.add(new int[]{tx, ty, tx + tw, ty + th, i});
        }

        // PASSE 2 : icônes (flush obligatoire — cf. BuildToolScreen/KitsScreen)
        ctx.draw();
        float k = Math.max(1f, tw / 44f);
        for (int i = 0; i < n; i++) {
            if (catIcon[i] == null || catIcon[i].isEmpty()) continue;
            int tx = cx + i * (tw + gap);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(tx + tw / 2f - 8 * k, ty + th * 0.30f - 8 * k, 0);
            ctx.getMatrices().scale(k, k, 1f);
            ctx.drawItem(catIcon[i], 0, 0);
            ctx.getMatrices().pop();
        }
        ctx.draw();

        // PASSE 3 : textes
        for (int i = 0; i < n; i++) {
            int tx = cx + i * (tw + gap);
            HarborLayout.label(ctx, textRenderer, catName[i], tx, (int) (ty + th * 0.60f), tw, 10, PLATE_CREAM);
            HarborLayout.label(ctx, textRenderer, catCount[i], tx, (int) (ty + th * 0.60f) + 11, tw, 10, PLATE_SOFT);
        }
    }

    // ── VUE 2 : grille scrollable d'une catégorie ───────────────────────
    private void renderCategory(DrawContext ctx, int mx, int my, int cx, int cy, int cw, int chh) {
        List<Row> list = byCat.get(view);
        final int cols = 3;
        int gap = Math.max(2, cw / 130);
        int barW = 5;
        int cellW = (cw - barW - gap * cols) / cols;
        int cellH = MathHelper.clamp(chh / 5, 22, 34);
        int rowsN = (list.size() + cols - 1) / cols;
        gridContentH = rowsN * (cellH + gap);
        gridRect = new int[]{cx, cy, cx + cw, cy + chh, 0};

        // noms tronqués : reconstruits SEULEMENT si la largeur de case a changé
        int textW = cellW - 24;
        if (cachedCellW != cellW) {
            cachedCellW = cellW;
            for (Row r : rows) r.clipped = clip(r.name, textW);
        }

        scroll += (scrollTarget - scroll) * 0.4f;
        if (Math.abs(scrollTarget - scroll) < 0.4f) scroll = scrollTarget;
        int maxScroll = Math.max(0, gridContentH - chh);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);

        boolean blocked = modal != null;
        if (list.isEmpty()) return;
        int first = MathHelper.clamp((int) (scroll / (cellH + gap)) * cols, 0, list.size() - 1);
        int last = Math.min(list.size() - 1, first + (chh / (cellH + gap) + 2) * cols);
        final int step = cellH + gap, colStep = cellW + gap;
        final int baseY = cy - (int) scroll;

        ctx.enableScissor(cx, cy, cx + cw, cy + chh);

        // PASSE 1 : plaques + survol
        for (int i = first; i <= last; i++) {
            int px = cx + (i % cols) * colStep, py = baseY + (i / cols) * step;
            plate(ctx, px, py, cellW, cellH);
            boolean hov = !blocked && HarborLayout.hit(mx, my, px, py, cellW, cellH)
                    && my >= cy && my <= cy + chh;
            if (hov) HarborShaders.rrect(ctx, px + 1, py + 1, cellW - 2, cellH - 2, 6, HOVER);
            itemZones.add(new int[]{px, py, px + cellW, py + cellH, i});
        }

        // PASSE 2 : icônes (flush obligatoire entre les passes — cf. BuildToolScreen:155)
        ctx.draw();
        for (int i = first; i <= last; i++) {
            ctx.drawItem(list.get(i).stack,
                    cx + (i % cols) * colStep + 4, baseY + (i / cols) * step + (cellH - 16) / 2);
        }
        ctx.draw();

        // PASSE 3 : textes
        for (int i = first; i <= last; i++) {
            Row r = list.get(i);
            int px = cx + (i % cols) * colStep, py = baseY + (i / cols) * step;
            ctx.drawText(textRenderer, r.clipped, px + 23, py + 4, PLATE_CREAM, false);
            ctx.drawText(textRenderer, r.buy, px + 23, py + cellH - 12, BUY_C, false);
            HarborLayout.right(ctx, textRenderer, r.sell, px + cellW - 4, py + cellH - 16, 12, SELL_C);
        }
        ctx.draw();
        ctx.disableScissor();

        // survol → infobulle vanilla (dessinée hors scissor, en fin de frame)
        if (!blocked && HarborLayout.hit(mx, my, cx, cy, cw, chh)) {
            for (int[] z : itemZones) {
                if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    tooltipStack = list.get(z[4]).stack;
                    break;
                }
            }
        }

        // barre de défilement
        if (maxScroll > 0) {
            int sx = cx + cw - barW + 1;
            float frac = chh / (float) gridContentH;
            float thumbH = Math.max(14, chh * frac);
            float pos = scroll / maxScroll;
            HarborShaders.rrect(ctx, sx, cy, 3, chh, 1.5f, 0x333A2415);
            HarborShaders.rrect(ctx, sx, cy + (chh - thumbH) * pos, 3, thumbH, 1.5f, 0xCCB37E36);
        }
    }

    // ── VUE 3 : fenêtre de quantité ─────────────────────────────────────
    private void renderModal(DrawContext ctx, int mx, int my, int ix, int iy, int iw, int ih) {
        int mw = Math.min(iw - 8, 232);
        int mh = Math.min(ih - 6, 152);
        int x = ix + (iw - mw) / 2, y = iy + (ih - mh) / 2;
        modalRect = new int[]{x, y, x + mw, y + mh, 0};

        long totBuy = (long) modal.buyP * qty;
        long totSell = (long) modal.sellP * qty;
        boolean canBuy = qty > 0 && balance >= totBuy && roomFor >= qty;
        boolean canSell = qty > 0 && owned >= qty;

        if (tTotalBuy == null) {
            tTotalBuy = t("ACHAT  " + Gold.format(totBuy) + " " + Gold.SYMBOL);
            tTotalSell = t("VENTE  " + Gold.format(totSell) + " " + Gold.SYMBOL);
            tAfterBuy = t("→ " + Gold.format(balance - totBuy));
            tAfterSell = t("→ " + Gold.format(balance + totSell));
            tOwned = t("en poche : " + owned + "   place : " + roomFor);
            tUnit = t(Gold.format(modal.buyP) + " " + Gold.SYMBOL + " / "
                    + Gold.format(modal.sellP) + " " + Gold.SYMBOL + " l'unité");
        }

        // ── PASSE 1 : formes ──
        ctx.fill(0, 0, width, height, 0x77000000);
        HarborShaders.rrect(ctx, x, y, mw, mh, 9, MODAL_BG, 0, 0);
        HarborShaders.rrect(ctx, x, y, mw, mh, 9, MODAL_EDGE, 0, 1.4f);

        int p = 8;
        int lx = x + p, lw = mw - p * 2;

        // champ de quantité (logement creusé)
        int fy = y + 34, fh = 15;
        HarborShaders.rrect(ctx, lx, fy, lw, fh, fh / 2f, 0x66000000);

        // raccourcis −64 −8 −1 / +1 +8 +64
        int qy = fy + fh + 4, qh = 13;
        int qgap = 2, qw = (lw - qgap * 5) / 6;
        for (int i = 0; i < 6; i++) {
            int bx = lx + i * (qw + qgap);
            boolean hov = HarborLayout.hit(mx, my, bx, qy, qw, qh);
            HarborShaders.rrect(ctx, bx, qy, qw, qh, 4, hov ? BTN_OCRE_HOT : BTN_OCRE);
            modalZones.add(new int[]{bx, qy, bx + qw, qy + qh, 100 + i});
        }

        // 1 STACK / MAX ACHAT / MAX VENTE
        int sy = qy + qh + 3, sh = 13;
        int sw = (lw - 4) / 3;
        for (int i = 0; i < 3; i++) {
            int bx = lx + i * (sw + 2);
            boolean hov = HarborLayout.hit(mx, my, bx, sy, sw, sh);
            HarborShaders.rrect(ctx, bx, sy, sw, sh, 4, hov ? 0x88FFE8CC : 0x44FFE8CC);
            modalZones.add(new int[]{bx, sy, bx + sw, sy + sh, 200 + i});
        }

        // ACHETER / VENDRE
        int ay = y + mh - 20, ah = 16;
        int aw = (lw - 4) / 2;
        boolean buyHov = canBuy && HarborLayout.hit(mx, my, lx, ay, aw, ah);
        boolean sellHov = canSell && HarborLayout.hit(mx, my, lx + aw + 4, ay, aw, ah);
        HarborShaders.rrect(ctx, lx, ay, aw, ah, 6, !canBuy ? BTN_OFF : buyHov ? BTN_GREEN_HOT : BTN_GREEN);
        HarborShaders.rrect(ctx, lx + aw + 4, ay, aw, ah, 6, !canSell ? BTN_OFF : sellHov ? BTN_RED_HOT : BTN_RED);
        if (canBuy) modalZones.add(new int[]{lx, ay, lx + aw, ay + ah, 300});
        if (canSell) modalZones.add(new int[]{lx + aw + 4, ay, lx + aw * 2 + 4, ay + ah, 301});

        // fermeture ✕
        int cs = 12, cxx = x + mw - cs - 4, cyy = y + 4;
        boolean cHov = HarborLayout.hit(mx, my, cxx, cyy, cs, cs);
        HarborShaders.rrect(ctx, cxx, cyy, cs, cs, 6, cHov ? 0xCC9C4433 : 0x552A2018);
        modalZones.add(new int[]{cxx, cyy, cxx + cs, cyy + cs, 400});

        // ── PASSE 2 : icône ──
        ctx.draw();
        ctx.drawItem(modal.stack, lx, y + 5);
        ctx.draw();

        // ── PASSE 3 : textes ──
        ctx.drawText(textRenderer, modal.clipped != null ? modal.clipped : modal.name,
                lx + 21, y + 6, PLATE_CREAM, false);
        ctx.drawText(textRenderer, tUnit, lx + 21, y + 17, PLATE_SOFT, false);
        ctx.drawText(textRenderer, tOwned, lx, y + 27, PLATE_DIM, false);
        HarborLayout.label(ctx, textRenderer, T_CLOSE, cxx, cyy, cs, cs, PLATE_CREAM);

        for (int i = 0; i < 6; i++) {
            HarborLayout.label(ctx, textRenderer, T_DELTA[i], lx + i * (qw + qgap), qy, qw, qh, PLATE_CREAM);
        }
        for (int i = 0; i < 3; i++) {
            HarborLayout.label(ctx, textRenderer, T_SHORTCUT[i], lx + i * (sw + 2), sy, sw, sh, PLATE_CREAM);
        }

        int ty = sy + sh + 4;
        ctx.drawText(textRenderer, tTotalBuy, lx, ty, canBuy ? BUY_C : PLATE_DIM, false);
        HarborLayout.right(ctx, textRenderer, tAfterBuy, lx + lw, ty - 1, 10, canBuy ? GOLD : PLATE_DIM);
        ctx.drawText(textRenderer, tTotalSell, lx, ty + 10, canSell ? SELL_C : PLATE_DIM, false);
        HarborLayout.right(ctx, textRenderer, tAfterSell, lx + lw, ty + 9, 10, canSell ? GOLD : PLATE_DIM);

        HarborLayout.label(ctx, textRenderer, T_BUY, lx, ay, aw, ah, canBuy ? PLATE_CREAM : PLATE_DIM);
        HarborLayout.label(ctx, textRenderer, T_SELL, lx + aw + 4, ay, aw, ah, canSell ? PLATE_CREAM : PLATE_DIM);

        // le champ éditable est un widget vanilla : positionné ici, dessiné par super.render()
        qtyField.setX(lx + 6);
        qtyField.setY(fy + (fh - 8) / 2);
        qtyField.setWidth(lw - 12);
        qtyField.visible = true;
    }

    // ══════════════════════════════════════════════════════════════════
    //  interaction
    // ══════════════════════════════════════════════════════════════════
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (modal != null) {
            for (int[] z : modalZones) {
                if (in(z, mx, my)) { modalAction(z[4]); return true; }
            }
            if (!in(modalRect, mx, my)) { closeModal(); return true; }
            return super.mouseClicked(mx, my, button);   // le champ garde le focus
        }
        if (backZone != null && in(backZone, mx, my)) { goMenu(); return true; }
        for (int[] z : catZones) {
            if (in(z, mx, my)) { openCategory(z[4]); return true; }
        }
        if (gridRect != null && in(gridRect, mx, my)) {
            for (int[] z : itemZones) {
                if (in(z, mx, my)) { openModal(byCat.get(view).get(z[4])); return true; }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void modalAction(int id) {
        if (id >= 100 && id < 106) {
            setQty(qty + DELTAS[id - 100], true);
            sfx(HarborSounds.UI_CLICK, 1.1f);
        } else if (id == 200) {
            setQty(modal.maxStack, true);
            sfx(HarborSounds.UI_CLICK, 1.3f);
        } else if (id == 201) {
            // MAX ACHAT = ce que le SOLDE permet, borné par la place en inventaire
            long affordable = modal.buyP <= 0 ? 0 : balance / modal.buyP;
            setQty((int) Math.min(Math.min(affordable, roomFor), Shop.MAX_QTY), true);
            sfx(HarborSounds.UI_SELECT, 1.2f);
        } else if (id == 202) {
            // MAX VENTE = tout ce que l'on possède réellement
            setQty(Math.min(owned, Shop.MAX_QTY), true);
            sfx(HarborSounds.UI_SELECT, 0.9f);
        } else if (id == 300) {
            send(modal.index, qty, false);
        } else if (id == 301) {
            send(modal.index, qty, true);
        } else if (id == 400) {
            closeModal();
        }
    }

    private void send(int index, int q, boolean sell) {
        if (q < 1) return;
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(new ShopActionPayload(index, q, sell));
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (modal != null) return true;                       // la modale absorbe la molette
        if (view >= 0 && gridRect != null && in(gridRect, mx, my)) {
            int maxScroll = Math.max(0, gridContentH - (gridRect[3] - gridRect[1]));
            scrollTarget = MathHelper.clamp(scrollTarget - (float) v * 22f, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 256) {                                     // Échap
            if (modal != null) { closeModal(); return true; }
            if (view >= 0) { goMenu(); return true; }
            close();
            return true;
        }
        if (modal != null && qtyField != null && qtyField.isFocused()) {
            return qtyField.keyPressed(key, scan, mods) || super.keyPressed(key, scan, mods);
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char c, int mods) {
        if (modal != null && qtyField != null && qtyField.isFocused()) {
            if (c < '0' || c > '9') return true;              // champ NUMÉRIQUE strict
            return qtyField.charTyped(c, mods);
        }
        return super.charTyped(c, mods);
    }

    // ── navigation ──────────────────────────────────────────────────────
    private void goMenu() {
        view = -1;
        scroll = scrollTarget = 0;
        closeModal();
        sfx(HarborSounds.UI_TAB_SWITCH, 0.9f);
    }

    private void openCategory(int c) {
        view = c;
        scroll = scrollTarget = 0;
        sfx(HarborSounds.UI_TAB_SWITCH, 1.2f);
    }

    private void openModal(Row r) {
        modal = r;
        recount();
        setQty(1, true);
        markTotalsDirty();
        if (qtyField != null) { qtyField.visible = true; setFocused(qtyField); qtyField.setFocused(true); }
        sfx(HarborSounds.UI_SELECT, 1.0f);
    }

    private void closeModal() {
        modal = null;
        if (qtyField != null) { qtyField.visible = false; qtyField.setFocused(false); setFocused(null); }
        sfx(HarborSounds.UI_CLICK, 0.85f);
    }

    /** recompte possession + place — affichage seulement, le serveur revérifie. */
    private void recount() {
        owned = 0;
        roomFor = 0;
        if (modal == null || client == null || client.player == null) return;
        Item item = modal.stack.getItem();
        int max = modal.maxStack;
        var inv = client.player.getInventory();
        for (int i = 0; i <= 36; i++) {
            ItemStack s = inv.getStack(i < 36 ? i : 40);
            if (s.isEmpty()) { roomFor += max; continue; }
            if (s.getItem() != item || s.isDamaged()
                    || s.contains(DataComponentTypes.CUSTOM_NAME)
                    || !s.getEnchantments().isEmpty()) continue;
            owned += s.getCount();
            roomFor += Math.max(0, max - s.getCount());
        }
        roomFor = Math.min(roomFor, Shop.MAX_QTY);
    }

    // ── utilitaires ─────────────────────────────────────────────────────
    private void plate(DrawContext ctx, int x, int y, int w, int h) {
        ctx.drawTexture(TEX_SHADOW, x, y, w, h, 0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
    }

    /** tronque un libellé à {@code maxW} px — appelé UNIQUEMENT au changement de largeur. */
    private Text clip(Text src, int maxW) {
        String s = src.getString();
        if (maxW <= 0 || textRenderer.getWidth(src) <= maxW) return src;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW) sb.setLength(sb.length() - 1);
        return t(sb + "…");
    }

    private static boolean in(int[] z, double mx, double my) {
        return z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3];
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
