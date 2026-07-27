package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Market;
import gg.echelon.harbor.game.Waves;
import gg.echelon.harbor.network.MarketActionPayload;
import gg.echelon.harbor.network.MarketDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * HARBOR MARKET v2 — dossier bleu royal PLEIN ÉCRAN sur verre dépoli (DA
 * donjons). Onglet BOUTIQUE : catégories en liste, grille de cartes, prix
 * vivants. Onglet HÔTEL DES VENTES : recherche, tri prix/récent, filtre mes
 * ventes, publication, réclamation.
 */
public class MarketScreen extends Screen {

    private static final int W = 560, H = 356;

    // ── métriques propres à l'écran (une seule source, partagée rendu/hit-test) ──
    /** largeur de la colonne des catégories (boutique). */
    private static final int PANEL_W = 116;
    /** hauteur de ligne UNIQUE de l'écran (catégories + annonces du HDV). */
    private static final int ROW = 24;
    /** lignes d'annonces visibles dans le HDV. */
    private static final int ROWS = 8;
    /** grille de cartes de la boutique. */
    private static final int COLS = 5, CARD_W = 69, CARD_H = 82, CARD_GAP = 6, GRID_MAX = 15;
    /** décalage du bandeau de publication sous le haut du corps de dossier. */
    private static final int PUBLISH_DY = 282;

    // ── couleurs SPÉCIFIQUES à l'écran (pas d'équivalent dans le kit) ──────────
    private static final int CARD_BG = 0x9A0F2168, CARD_BG_HOVER = 0xFF16305E;
    private static final int CARD_SHADOW = 0x3317242A;
    private static final int PROMO = 0xFF1E8A6E, PROMO_TEXT = 0xFFDFFBE9;
    private static final int PRICE_TAG = 0xE617242A;
    private static final int MINE_TINT = 0x1EF2B33D;

    private MarketDataPayload data;
    private int tab = 0;          // 0 boutique, 1 hdv
    private int category = 0;
    private int scroll = 0;
    private int askPrice = 10;
    private int sort = 0;         // 0 récent, 1 prix ↑, 2 prix ↓
    private boolean mineOnly = false;
    private TextFieldWidget search;
    private long openedAt;
    private boolean captured;

    public MarketScreen(MarketDataPayload data) {
        super(Text.translatable("harbor.ui.market.title"));
        this.data = data;
    }

    public void update(MarketDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }
    private int py() { return height / 2 - H / 2; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
        search = new TextFieldWidget(textRenderer, px() + HarborLayout.PAD + 22,
                HarborUi.bodyY(py()) + HarborLayout.TITLE_BLOCK + 4, 168, 14, Text.literal(""));
        search.setPlaceholder(Text.translatable("harbor.ui.market.search_placeholder"));
        search.setDrawsBackground(false);
        search.setMaxLength(24);
        search.setEditableColor(CREAM & 0xFFFFFF);
        addDrawableChild(search);
        search.visible = tab == 1;
    }

    private int emeralds() {
        var pl = MinecraftClient.getInstance().player;
        int n = 0;
        for (int i = 0; i < pl.getInventory().size(); i++) {
            if (pl.getInventory().getStack(i).getItem() == Items.EMERALD) n += pl.getInventory().getStack(i).getCount();
        }
        return n;
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        // NO-OP : fond peint en tête de render(), sinon super.render() le repeindrait par-dessus l'UI
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        this._hoverTab = HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.market.tab.shop"), tr("harbor.ui.market.tab.auction")}, tab, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        // solde + météo des cours : deux pastilles du kit en haut-droite (elles ne
        // marchent plus sur le titre, qui vit à gauche sur la même bande)
        var world = MinecraftClient.getInstance().world;
        float e = Waves.energy(world);
        String meteo = e > 0.6f ? tr("harbor.ui.market.weather.storm")
                : e < 0.35f ? tr("harbor.ui.market.weather.calm")
                : world.isRaining() ? tr("harbor.ui.market.weather.rain") : tr("harbor.ui.market.weather.normal");
        int soldeW = HarborLayout.badge(ctx, textRenderer, "◆ " + emeralds(),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.badge(ctx, textRenderer, meteo,
                x + W - HarborLayout.PAD - soldeW - HarborLayout.GAP,
                HarborLayout.titleY(bodyY), 18,
                e > 0.6f ? HarborLayout.GOLD : HarborLayout.PALE);

        search.visible = tab == 1;
        if (search.visible) {
            search.setX(x + HarborLayout.PAD + 22);
            search.setY(HarborLayout.contentY(bodyY) + 4);
        }

        if (tab == 0) renderShop(ctx, x, bodyY, mouseX, mouseY);
        else renderHdv(ctx, x, bodyY, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);
    }

    // ══ BOUTIQUE ══════════════════════════════════════════════════════
    /** X de la 1re colonne de cartes (source unique rendu/hit-test). */
    private int gridX(int x) {
        return x + HarborLayout.PAD + PANEL_W + HarborLayout.GAP + 8;
    }

    /** Y de la 1re rangée de cartes. */
    private int gridY(int bodyY) { return HarborLayout.contentY(bodyY) + 4; }

    private void renderShop(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.market.shop_headline"), W - 2 * HarborLayout.PAD - 160, CREAM);

        // colonne catégories (conteneur creusé + lignes du kit)
        int listX = x + HarborLayout.PAD, listY = HarborLayout.contentY(bodyY);
        int boxH = Market.CATEGORIES.length * ROW + 8;
        HarborShaders.rrect(ctx, listX, listY - 4, PANEL_W, boxH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, listX, listY - 4, PANEL_W, boxH, HarborLayout.RADIUS); // zone creusée
        for (int c = 0; c < Market.CATEGORIES.length; c++) {
            int cy = listY + c * ROW;
            boolean sel = category == c;
            boolean hover = HarborLayout.hit(mouseX, mouseY, listX + 4, cy, PANEL_W - 8, ROW - 2);
            HarborLayout.rowBg(ctx, listX + 4, cy, PANEL_W - 8, ROW - 2, sel, hover);
            HarborLayout.left(ctx, textRenderer, Market.CATEGORIES[c], listX + 14, cy, ROW - 2,
                    sel ? CREAM : HarborLayout.PALE);
        }
        // vendre main
        int sy = listY + Market.CATEGORIES.length * ROW + 12;
        HarborUi.button(ctx, textRenderer, listX, sy, PANEL_W, 24, tr("harbor.ui.market.sell_hand"), mouseX, mouseY, YELLOW & 0xFFFFFF);
        ctx.drawText(textRenderer, t(tr("harbor.ui.market.sell_hand_hint")), listX, sy + 28, HarborLayout.SUBTLE, false);
        // REGISTRE DES VOYAGES (Phase 2) : le HDV mène aussi aux contrats
        int vy = sy + 44;
        HarborUi.button(ctx, textRenderer, listX, vy, PANEL_W, 24, tr("harbor.ui.market.voyages"), mouseX, mouseY, ORANGE & 0xFFFFFF);
        _voyagesZone = new int[]{listX, vy, listX + PANEL_W, vy + 24};

        // grille de cartes (conteneur creusé, calé sur PAD à droite)
        List<Integer> items = catalogOf(category);
        int contX = listX + PANEL_W + HarborLayout.GAP;
        int contW = (x + W - HarborLayout.PAD) - contX;
        int contH = (bodyY + PUBLISH_DY + 28) - (listY - 4);
        HarborShaders.rrect(ctx, contX, listY - 4, contW, contH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, contX, listY - 4, contW, contH, HarborLayout.RADIUS); // grille creusée
        int gx = gridX(x), gy = gridY(bodyY);
        for (int i = 0; i < items.size() && i < GRID_MAX; i++) {
            int idx = items.get(i);
            var entry = Market.CATALOG.get(idx);
            int cx = gx + (i % COLS) * (CARD_W + CARD_GAP), cy = gy + (i / COLS) * (CARD_H + CARD_GAP);
            boolean hover = HarborLayout.hit(mouseX, mouseY, cx, cy, CARD_W, CARD_H);
            int lift = hover ? 2 : 0;
            // profondeur : ombre portée douce sous la carte (elle décolle au survol)
            HarborShaders.shadow(ctx, cx + 1, cy - lift + 3, CARD_W - 2, CARD_H - 2, 9,
                    hover ? 7f : 5f, CARD_SHADOW);
            HarborShaders.rrect(ctx, cx, cy - lift, CARD_W, CARD_H, 9,
                    hover ? CARD_BG_HOVER : CARD_BG, 0, 0, 0.08f);
            HarborShaders.embossTop(ctx, cx, cy - lift, CARD_W, CARD_H, 9); // carte bombée
            if (hover) HarborShaders.outline(ctx, cx, cy - lift, CARD_W, CARD_H, 9, 1.2f, 0x66FFFFFF);
            ctx.drawItem(entry.stack(), cx + CARD_W / 2 - 8, cy + 8 - lift);
            ctx.drawText(textRenderer, t("×" + entry.stack().getCount()),
                    cx + CARD_W / 2 + 8, cy + 16 - lift, CREAM, true);
            var world = MinecraftClient.getInstance().world;
            int price = Market.price(world, idx);
            boolean promo = price < entry.basePrice();
            String tag = (promo ? "▼ " : "") + price + " ◆";
            int tw2 = textRenderer.getWidth(t(tag));
            HarborShaders.rrect(ctx, cx + CARD_W / 2f - tw2 / 2f - 6, cy + 30 - lift, tw2 + 12, 14, 7,
                    promo ? PROMO : PRICE_TAG);
            HarborLayout.label(ctx, textRenderer, t(tag), cx, cy + 30 - lift, CARD_W, 14,
                    promo ? PROMO_TEXT : HarborLayout.GOLD);
            String name = entry.stack().getName().getString();
            if (textRenderer.getWidth(t(name)) > CARD_W - 8)
                name = textRenderer.trimToWidth(name, CARD_W - 14) + "…";
            HarborLayout.label(ctx, textRenderer, name, cx, cy + 48 - lift, CARD_W, 12,
                    hover ? CREAM : HarborLayout.PALE);
            if (hover) HarborLayout.label(ctx, textRenderer, tr("harbor.ui.market.click_buy"),
                    cx, cy + 62 - lift, CARD_W, 12, HarborLayout.GREEN);
        }
    }

    // PERF : Market.CATALOG est immuable côté client — ce filtrage donnait le même
    // résultat à chaque frame, en réallouant une liste à chaque fois.
    private static final java.util.Map<Integer, List<Integer>> CATALOG_CACHE =
            new java.util.HashMap<>();

    private List<Integer> catalogOf(int cat) {
        return CATALOG_CACHE.computeIfAbsent(cat, c -> {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < Market.CATALOG.size(); i++) {
                if (Market.CATALOG.get(i).category() == c) out.add(i);
            }
            return out;
        });
    }

    // ══ HÔTEL DES VENTES ══════════════════════════════════════════════
    // PERF : filtered() était appelée à chaque frame (rendu, scroll, clics) et
    // refaisait à chaque fois le filtrage ET un tri COMPLET de toutes les annonces.
    // Le pire y était `l.stack().getName().getString()` : résoudre le nom d'un
    // ItemStack construit un Text et l'aplatit en String — par annonce, par frame.
    // Le résultat ne dépend pourtant que de (données reçues, recherche, mineOnly,
    // tri), qui ne changent qu'à une action du joueur ou à un paquet réseau.
    private List<MarketDataPayload.Listing> _filtCache;
    private Object _filtData;
    private String _filtQ;
    private boolean _filtMine;
    private int _filtSort = -1;

    private List<MarketDataPayload.Listing> filtered() {
        String q = search != null ? search.getText().toLowerCase() : "";
        if (_filtCache != null && _filtData == data && _filtSort == sort
                && _filtMine == mineOnly && q.equals(_filtQ)) {
            return _filtCache;
        }
        List<MarketDataPayload.Listing> out = new ArrayList<>();
        for (var l : data.listings()) {
            if (mineOnly && !l.mine()) continue;
            if (q.isEmpty() || l.stack().getName().getString().toLowerCase().contains(q)
                    || l.seller().toLowerCase().contains(q)) {
                out.add(l);
            }
        }
        if (sort == 1) out.sort(Comparator.comparingInt(MarketDataPayload.Listing::price));
        else if (sort == 2) out.sort(Comparator.comparingInt(MarketDataPayload.Listing::price).reversed());
        _filtCache = out;
        _filtData = data;
        _filtQ = q;
        _filtMine = mineOnly;
        _filtSort = sort;
        return out;
    }

    private void renderHdv(DrawContext ctx, int x, int bodyY, int mouseX, int mouseY) {
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.market.auction_headline"), W - 2 * HarborLayout.PAD - 160, CREAM);

        int lx = x + HarborLayout.PAD, lw = W - 2 * HarborLayout.PAD;
        int barY = HarborLayout.contentY(bodyY);

        // barre de recherche (champ creusé) + tris + filtre
        int searchW = 200;
        HarborShaders.rrect(ctx, lx, barY, searchW, HarborLayout.BTN_H, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, lx, barY, searchW, HarborLayout.BTN_H, HarborLayout.RADIUS); // champ creusé
        HarborLayout.left(ctx, textRenderer, "🔍", lx + 8, barY, HarborLayout.BTN_H, HarborLayout.SUBTLE);

        String[] sorts = {tr("harbor.ui.market.sort.recent"), tr("harbor.ui.market.sort.price_asc"), tr("harbor.ui.market.sort.price_desc")};
        int bx = lx + searchW + HarborLayout.GAP;
        this._sortZones = new int[sorts.length + 1][];
        for (int i = 0; i < sorts.length; i++) {
            int bw = textRenderer.getWidth(t(sorts[i])) + 16;
            boolean sel = sort == i;
            boolean hover = HarborLayout.hit(mouseX, mouseY, bx, barY, bw, HarborLayout.BTN_H);
            HarborLayout.button(ctx, textRenderer, bx, barY, bw, HarborLayout.BTN_H, sorts[i],
                    hover, true, sel ? CREAM : CARD_BG_HOVER);
            _sortZones[i] = new int[]{bx, barY, bx + bw, barY + HarborLayout.BTN_H};
            bx += bw + 6;
        }
        String mineLbl = tr("harbor.ui.market.mine");
        int mw = textRenderer.getWidth(t(mineLbl)) + 16;
        boolean mineHover = HarborLayout.hit(mouseX, mouseY, bx, barY, mw, HarborLayout.BTN_H);
        HarborLayout.button(ctx, textRenderer, bx, barY, mw, HarborLayout.BTN_H, mineLbl,
                mineHover, true, mineOnly ? YELLOW : CARD_BG_HOVER);
        _sortZones[sorts.length] = new int[]{bx, barY, bx + mw, barY + HarborLayout.BTN_H};

        // liste des annonces (conteneur creusé + lignes du kit)
        var list = filtered();
        int ly = barY + HarborLayout.BTN_H + HarborLayout.GAP;
        HarborShaders.rrect(ctx, lx, ly, lw, ROWS * ROW + 8, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, lx, ly, lw, ROWS * ROW + 8, HarborLayout.RADIUS); // liste creusée
        int rx = lx + 4, rw = lw - 8;
        if (list.isEmpty()) {
            HarborLayout.left(ctx, textRenderer, data.listings().isEmpty()
                    ? tr("harbor.ui.market.no_listings")
                    : tr("harbor.ui.market.no_results"), rx + 10, ly + 4, ROW, HarborLayout.PALE);
        }
        this._rowZones = new ArrayList<>();
        for (int r = 0; r < ROWS; r++) {
            int idx = scroll + r;
            if (idx >= list.size()) break;
            var l = list.get(idx);
            int ry = ly + 4 + r * ROW;
            int rh = ROW - 2;
            boolean hover = HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rh);
            HarborLayout.rowBg(ctx, rx, ry, rw, rh, false, hover);
            if (l.mine()) HarborShaders.rrect(ctx, rx, ry, rw, rh, 9, MINE_TINT);
            ctx.drawItem(l.stack(), rx + 4, ry + 3);
            // colonnes : nom (tronqué) | vendeur (tronqué) | prix aligné à DROITE
            int nameX = rx + 26, sellerX = rx + 240, priceRight = rx + 380;
            String name = "×" + l.stack().getCount() + "  " + l.stack().getName().getString();
            HarborLayout.left(ctx, textRenderer, trim(name, sellerX - nameX - HarborLayout.GAP),
                    nameX, ry, rh, l.mine() ? HarborLayout.GOLD : CREAM);
            HarborLayout.left(ctx, textRenderer, trim(l.seller(), 88),
                    sellerX, ry, rh, HarborLayout.SUBTLE);
            HarborLayout.right(ctx, textRenderer, l.price() + " ◆", priceRight, ry, rh, HarborLayout.GOLD);
            if (hover) {
                String btn = l.mine() ? tr("harbor.ui.market.remove") : tr("harbor.ui.market.buy");
                int bw2 = textRenderer.getWidth(t(btn)) + 14;
                HarborLayout.button(ctx, textRenderer, rx + rw - bw2 - 3, ry + 1, bw2, rh,
                        btn, true, true, l.mine() ? RED : CREAM);
            }
            _rowZones.add(new int[]{rx, ry, rx + rw, ry + rh, idx});
        }

        // barre de publication
        int by = bodyY + PUBLISH_DY;
        String lbl = tr("harbor.ui.market.publish_label");
        HarborLayout.left(ctx, textRenderer, lbl, lx, by, HarborLayout.BTN_H, HarborLayout.PALE);
        String[] btns = {"−10", "−1", askPrice + " ◆", "+1", "+10"};
        int px2 = lx + textRenderer.getWidth(t(lbl)) + HarborLayout.GAP * 2;
        this._priceZones = new int[btns.length][];
        for (int i = 0; i < btns.length; i++) {
            int bw2 = textRenderer.getWidth(t(btns[i])) + 16;
            boolean num = i == 2;
            if (num) {
                HarborLayout.label(ctx, textRenderer, btns[i], px2, by, bw2, HarborLayout.BTN_H, HarborLayout.GOLD);
            } else {
                boolean hover = HarborLayout.hit(mouseX, mouseY, px2, by, bw2, HarborLayout.BTN_H);
                HarborLayout.button(ctx, textRenderer, px2, by, bw2, HarborLayout.BTN_H, btns[i],
                        hover, true, CARD_BG_HOVER);
            }
            _priceZones[i] = new int[]{px2, by, px2 + bw2, by + HarborLayout.BTN_H};
            px2 += bw2 + 5;
        }
        // publier / réclamer : empilés depuis le bord droit (plus de chevauchement
        // avec la rangée de prix, qui restait figée à x+150)
        int right = x + W - HarborLayout.PAD;
        if (data.credits() > 0) {
            HarborUi.button(ctx, textRenderer, right - 114, by, 114, 24,
                    "◆ " + data.credits(), mouseX, mouseY, YELLOW & 0xFFFFFF);
            this._claimZone = new int[]{right - 114, by, right, by + 24};
            right -= 114 + HarborLayout.GAP;
        } else {
            this._claimZone = null;
        }
        HarborUi.button(ctx, textRenderer, right - 110, by, 110, 24, tr("harbor.ui.market.publish"), mouseX, mouseY, TEAL & 0xFFFFFF);
        this._publishZone = new int[]{right - 110, by, right, by + 24};
    }

    /** tronque proprement un libellé à largeur variable (fonte smooth) + « … ». */
    private String trim(String s, int maxW) {
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        return textRenderer.trimToWidth(s, Math.max(8, maxW - 6)) + "…";
    }

    // ══ interactions ══════════════════════════════════════════════════
    private int _hoverTab = -1;
    private int[][] _sortZones = new int[0][];
    private int[][] _priceZones = new int[0][];
    private List<int[]> _rowZones = new ArrayList<>();
    private int[] _publishZone, _claimZone, _voyagesZone;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (_hoverTab >= 0) {
            tab = _hoverTab;
            scroll = 0;
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.0f);
            return true;
        }
        int x = px(), bodyY = HarborUi.bodyY(py());
        if (tab == 0) {
            int listX = x + HarborLayout.PAD, listY = HarborLayout.contentY(bodyY);
            for (int c = 0; c < Market.CATEGORIES.length; c++) {
                int cy = listY + c * ROW;
                if (HarborLayout.hit(mx, my, listX + 4, cy, PANEL_W - 8, ROW - 2)) {
                    category = c;
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.1f);
                    return true;
                }
            }
            int sy = listY + Market.CATEGORIES.length * ROW + 12;
            if (HarborLayout.hit(mx, my, listX, sy, PANEL_W, 24)) {
                ClientPlayNetworking.send(new MarketActionPayload((byte) 1, 0));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.2f);
                return true;
            }
            if (_voyagesZone != null && mx >= _voyagesZone[0] && mx <= _voyagesZone[2]
                    && my >= _voyagesZone[1] && my <= _voyagesZone[3]) {
                sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
                if (client != null && client.player != null) client.player.networkHandler.sendChatCommand("voyages");
                return true;
            }
            List<Integer> items = catalogOf(category);
            int gx = gridX(x), gy = gridY(bodyY);
            for (int i = 0; i < items.size() && i < GRID_MAX; i++) {
                int cx = gx + (i % COLS) * (CARD_W + CARD_GAP), cy = gy + (i / COLS) * (CARD_H + CARD_GAP);
                if (HarborLayout.hit(mx, my, cx, cy, CARD_W, CARD_H)) {
                    ClientPlayNetworking.send(new MarketActionPayload((byte) 0, items.get(i)));
                    sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.4f);
                    return true;
                }
            }
        } else {
            for (int i = 0; i < _sortZones.length; i++) {
                int[] z = _sortZones[i];
                if (z != null && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    if (i < 3) sort = i;
                    else mineOnly = !mineOnly;
                    scroll = 0;
                    sfx(gg.echelon.harbor.HarborSounds.UI_SELECT, 1.2f);
                    return true;
                }
            }
            for (int[] z : _rowZones) {
                if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    var list = filtered();
                    if (z[4] < list.size()) {
                        ClientPlayNetworking.send(new MarketActionPayload((byte) 2, list.get(z[4]).id()));
                        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                    }
                    return true;
                }
            }
            int[] deltas = {-10, -1, 0, 1, 10};
            for (int i = 0; i < _priceZones.length; i++) {
                int[] z = _priceZones[i];
                if (deltas[i] != 0 && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                    askPrice = MathHelper.clamp(askPrice + deltas[i], 1, 999);
                    sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.6f);
                    return true;
                }
            }
            if (_publishZone != null && mx >= _publishZone[0] && mx <= _publishZone[2]
                    && my >= _publishZone[1] && my <= _publishZone[3]) {
                ClientPlayNetworking.send(new MarketActionPayload((byte) 3, askPrice));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.1f);
                return true;
            }
            if (_claimZone != null && mx >= _claimZone[0] && mx <= _claimZone[2]
                    && my >= _claimZone[1] && my <= _claimZone[3]) {
                ClientPlayNetworking.send(new MarketActionPayload((byte) 4, 0));
                sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.0f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        if (tab == 1) {
            int max = Math.max(0, filtered().size() - ROWS);
            scroll = MathHelper.clamp(scroll - (int) Math.signum(vy), 0, max);
        }
        return true;
    }

    @Override public boolean shouldPause() { return false; }
}
