package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Cosmetics;
import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.network.CosmeticActionPayload;
import gg.echelon.harbor.network.CosmeticsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN /cosmetics — DA MÉTAL commune aux écrans de bloc ({@link MachineSkin}).
 * Aucun asset dédié « cosmétiques » dans la direction ({@code shop.png} sert
 * déjà {@link ShopScreen}) : cadre générique plutôt qu'un doublon visuel.
 * Onglets par catégorie (Joueur / Armure / Item), grille de cartes (aperçu
 * couleur + nom + prix/état), solde CoinZ en entête. Boutons Acheter / Équiper
 * / Retirer → CosmeticActionPayload.
 */
public class CosmeticsScreen extends Screen {

    private static final int W = 452, H = 292;

    // couleurs propres à cet écran (cartes « papier » posées sur le cadre métal)
    private static final int PILL_GOLD = 0x33F2B33D;     // fond de la pilule de solde
    private static final int CARD_PAPER = 0xE6F2E9DA;    // fond de carte crème
    private static final int EQUIPPED_BG = 0xCC1E8A6E;   // pastille « équipé »
    private static final int EMPTY_TEXT = MachineSkin.CREAM_FAINT;   // message « aucun cosmétique »

    private CosmeticsDataPayload data;
    private int tab = 0;   // 0 PLAYER · 1 ARMOR · 2 ITEM
    private long openedAt;
    private boolean captured;

    /** zones cliquables reconstruites à chaque frame : {x0,y0,x1,y1, op, cosmeticIndex}. */
    private final List<int[]> actionZones = new ArrayList<>();
    private List<Cosmetics.Cosmetic> shown = new ArrayList<>();

    public CosmeticsScreen(CosmeticsDataPayload data) {
        super(Text.translatable("harbor.ui.cosmetics.title"));
        this.data = data;
    }

    public void update(CosmeticsDataPayload d) { this.data = d; }

    private int px() { return width / 2 - W / 2; }
    /** le dossier descend du demi-débord réservé au mot-symbole Harbor. */
    private int py() {
        int over = MachineSkin.wordOverhang(W);
        return Math.max(over + 2, height / 2 - H / 2 + over / 2);
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    private static Text tk(String key, Object... args) {
        return Text.translatable(key, args).setStyle(FONT);
    }

    private boolean unlocked(String id) { return data.unlocked().contains(id); }

    private boolean equipped(Cosmetics.Cosmetic c) {
        String[] eq = data.equipped();
        int i = c.slot().ordinal();
        return i < eq.length && c.id().equals(eq[i]);
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) { /* peint dans render() */ }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = px(), y = py() + (int) ((1 - open) * 26);

        String[] tabs = {
                tr("harbor.ui.cosmetics.tab.player"),
                tr("harbor.ui.cosmetics.tab.armor"),
                tr("harbor.ui.cosmetics.tab.item"),
        };
        int hoveredTab = MachineSkin.folder(ctx, textRenderer, x, y, W, H, tabs, tab, mouseX, mouseY);
        this._tabHover = hoveredTab;
        int bodyY = HarborUi.bodyY(y);

        // ── solde CoinZ (entête, à droite) — pas de titre display sur cet écran,
        //    le contenu démarre donc juste sous la pilule de solde ────────
        int pillH = 16, pillY = bodyY + HarborLayout.GAP - 2;
        String bal = CoinZ.SYMBOL + " " + CoinZ.format(data.balance());
        int bw = textRenderer.getWidth(t(bal)) + 18;
        HarborShaders.rrect(ctx, x + W - bw - HarborLayout.PAD, pillY, bw, pillH, pillH / 2f, PILL_GOLD);
        HarborLayout.label(ctx, textRenderer, t(bal), x + W - bw - HarborLayout.PAD, pillY,
                bw, pillH, HarborLayout.GOLD);

        // ── grille de cartes de la catégorie courante ──────────────────
        actionZones.clear();
        shown = catalogFor(tab);
        final int gapX = HarborLayout.GAP + 4, gapY = HarborLayout.GAP + 2;
        int gx = x + HarborLayout.PAD;
        int gy = pillY + pillH + HarborLayout.GAP;
        int gridW = W - HarborLayout.PAD * 2;
        int cardW = HarborLayout.colW(gridW, gapX, 2), cardH = 56;

        // ── pastille « n/N » débloqués de la catégorie, à gauche du solde ──
        int owned = 0;
        for (Cosmetics.Cosmetic c : shown) if (unlocked(c.id())) owned++;
        String cnt = "★ " + owned + "/" + shown.size();
        int cw2 = textRenderer.getWidth(t(cnt)) + 16;
        int cx2 = x + W - bw - HarborLayout.PAD - HarborLayout.GAP - cw2;
        HarborShaders.rrect(ctx, cx2, pillY, cw2, pillH, pillH / 2f, 0x33FFFFFF);
        HarborLayout.label(ctx, textRenderer, t(cnt), cx2, pillY, cw2, pillH, MachineSkin.CREAM_DIM);

        if (shown.isEmpty()) {
            ctx.drawCenteredTextWithShadow(textRenderer, tk("harbor.ui.cosmetics.empty"),
                    x + W / 2, y + H / 2 - 4, EMPTY_TEXT);
        }

        for (int i = 0; i < shown.size(); i++) {
            Cosmetics.Cosmetic c = shown.get(i);
            int col = i % 2, row = i / 2;
            int cx = HarborLayout.colX(gx, gridW, gapX, 2, col);
            int cy = gy + row * (cardH + gapY);
            card(ctx, cx, cy, cardW, cardH, c, i, mouseX, mouseY);
        }

        super.render(ctx, mouseX, mouseY, delta);
        MachineSkin.wordmark(ctx, x, y, W);   // EN DERNIER (règle projet)
    }

    /** carte : aperçu couleur + nom + état/prix + bouton d'action. */
    private void card(DrawContext ctx, int x, int y, int w, int h, Cosmetics.Cosmetic c,
                      int index, int mouseX, int mouseY) {
        HarborShaders.shadow(ctx, x + 1, y + 2, w, h, HarborLayout.RADIUS, 6f, 0x4A17242A);
        HarborShaders.rrect(ctx, x, y, w, h, HarborLayout.RADIUS, CARD_PAPER);
        HarborShaders.embossTop(ctx, x, y, w, h, HarborLayout.RADIUS);

        // pastille d'aperçu (couleur du cosmétique)
        int sw = 30;
        HarborShaders.rrect(ctx, x + 8, y + 8, sw, sw, 7, HarborLayout.INK);
        HarborShaders.rrect(ctx, x + 10, y + 10, sw - 4, sw - 4, 6, c.color());

        boolean owned = unlocked(c.id());
        boolean eq = equipped(c);
        boolean afford = data.balance() >= c.price();
        boolean premium = c.minRank() > 0;

        // nom + type (tronqués : la pastille « équipé » mange la fin de la ligne)
        int tx = x + 8 + sw + 8;
        int textW = x + w - 8 - tx - (eq ? 70 : 0);
        ctx.drawText(textRenderer, t(clip(tr(c.nameKey()), textW)), tx, y + 9, INK, false);
        String typeLabel = tr("harbor.ui.cosmetics.type." + c.type().name().toLowerCase());
        ctx.drawText(textRenderer, t(clip(typeLabel, x + w - 8 - tx)), tx, y + 21, DIM, false);

        // bouton d'action (bas de carte). Le rang est REVALIDÉ serveur à l'achat :
        // on autorise le clic dès que le solde suffit, le serveur renvoie un toast
        // si le grade manque (le client ne connaît pas les heures jouées).
        int bw2 = w - 16, bx = x + 8, by = y + h - 20;
        if (!owned) {
            String price = CoinZ.SYMBOL + " " + CoinZ.format(c.price());
            String label = price + "  ·  " + tr("harbor.ui.cosmetics.buy")
                    + (premium ? " ★" : "");
            // état DÉSACTIVÉ du kit quand le solde ne suffit pas (plus de gris bricolé)
            HarborLayout.button(ctx, textRenderer, bx, by, bw2, 16, clip(label, bw2 - 12),
                    HarborLayout.hit(mouseX, mouseY, bx, by, bw2, 16), afford, TEAL);
            if (afford) actionZones.add(new int[]{bx, by, bx + bw2, by + 16, 0, index});
        } else if (eq) {
            HarborLayout.button(ctx, textRenderer, bx, by, bw2, 16, tr("harbor.ui.cosmetics.unequip"),
                    HarborLayout.hit(mouseX, mouseY, bx, by, bw2, 16), true, ORANGE);
            actionZones.add(new int[]{bx, by, bx + bw2, by + 16, 2, index});
        } else {
            HarborLayout.button(ctx, textRenderer, bx, by, bw2, 16, tr("harbor.ui.cosmetics.equip"),
                    HarborLayout.hit(mouseX, mouseY, bx, by, bw2, 16), true, YELLOW);
            actionZones.add(new int[]{bx, by, bx + bw2, by + 16, 1, index});
        }

        // badge "équipé" en coin
        if (eq) {
            Text b = tk("harbor.ui.cosmetics.equipped");
            int wb = textRenderer.getWidth(b) + 10;
            HarborShaders.rrect(ctx, x + w - wb - 6, y + 8, wb, 12, 6, EQUIPPED_BG);
            HarborLayout.label(ctx, textRenderer, b, x + w - wb - 6, y + 8, wb, 12, CREAM);
        }
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private static List<Cosmetics.Cosmetic> catalogFor(int tab) {
        Cosmetics.Category cat = switch (tab) {
            case 1 -> Cosmetics.Category.ARMOR;
            case 2 -> Cosmetics.Category.ITEM;
            default -> Cosmetics.Category.PLAYER;
        };
        List<Cosmetics.Cosmetic> out = new ArrayList<>();
        for (Cosmetics.Cosmetic c : Cosmetics.CATALOG) if (c.category() == cat) out.add(c);
        return out;
    }

    private int _tabHover = -1;

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (_tabHover >= 0) {
            tab = _tabHover;
            sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.1f);
            return true;
        }
        for (int[] z : actionZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                byte op = (byte) z[4];
                Cosmetics.Cosmetic c = shown.get(z[5]);
                send(op, c.id());
                sfx(op == 0 ? gg.echelon.harbor.HarborSounds.UI_REWARD
                        : gg.echelon.harbor.HarborSounds.UI_CLICK, op == 0 ? 1.3f : 1.0f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void send(byte op, String id) {
        if (client != null && client.getNetworkHandler() != null) {
            ClientPlayNetworking.send(new CosmeticActionPayload(op, id));
        }
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
