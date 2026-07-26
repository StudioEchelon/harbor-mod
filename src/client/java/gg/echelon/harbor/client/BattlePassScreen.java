package gg.echelon.harbor.client;

import gg.echelon.harbor.network.BattlePassActionPayload;
import gg.echelon.harbor.network.BattlePassUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * ÉCRAN /battlepass — dossier plein écran sur verre dépoli, DA Harbor (moteur
 * SDF {@link HarborShaders}). Trois RANGÉES horizontales défilables (GRATUITE /
 * OR / DIAMANT), une carte par palier (icône + quantité + état), la barre de
 * progression XP du pass en tête, deux boutons d'achat CoinZ (Or / Diamant), et
 * le temps de saison restant.
 *
 * <p>Autorité serveur : chaque clic émet un {@link BattlePassActionPayload}
 * revalidé ; l'écran ne fait que dessiner l'état reçu ({@link BattlePassUiPayload}).
 * Rafraîchi toutes les 2 s tant qu'il est ouvert. Rendu en passes séparées par
 * rangée (formes → items → texte) : jamais deux VertexConsumers entrelacés.
 *
 * <p>ANIMATIONS (sobres, ~150-250 ms, ease-out, zéro allocation par frame) :
 * apparition en cascade des cartes, scale-up + glow au survol, barre XP qui se
 * remplit en lerp, halo pulsant sur les paliers réclamables, éclat SDF à la
 * réclamation, défilement horizontal lissé. Tous les états sont des floats
 * lerpés mis en cache — pas de {@code new} par frame.
 */
public class BattlePassScreen extends Screen {

    // dimensions de BASE (clampées à l'écran par winW()/winH())
    private static final int BASE_W = 728, BASE_H = 486;
    private static final int REFRESH_TICKS = 40;
    // rangées : accents de la DA (couleurs de rangée = spécifiques, pas de token)
    private static final int ROW_FREE = HarborLayout.TEAL, ROW_GOLD = HarborLayout.GOLD,
            ROW_DIAMOND = 0xFF6FD3E8;
    private static final String[] ROW_KEYS = {"harbor.ui.battlepass.row.free", "harbor.ui.battlepass.row.gold", "harbor.ui.battlepass.row.diamond"};

    // ── couleurs SPÉCIFIQUES à l'écran (le reste = tokens HarborLayout) ──
    private static final int FOLDER_BG = 0xF20D181E;      // corps du dossier
    private static final int FOLDER_SHADOW = 0x9017242A;  // ombre portée du dossier
    private static final int FOLDER_LINE = 0x33FFFFFF;    // liseré du dossier
    private static final int RULER_BG = 0x55101C2E;        // piste de la règle des paliers
    private static final int PIP_OFF = 0xFF1B2A32;         // pastille de palier non atteint
    private static final int TEXT_OFF = 0xFF6E8A96;        // texte de palier verrouillé
    private static final int TEXT_DONE = 0xFF8AA0A8;       // texte de palier réclamé
    private static final int CARD_CLAIM = 0x552AA88C, CARD_CLAIM_HOVER = 0x775AE68C;
    private static final int CARD_CLAIMED = 0x33143028, CARD_TO_BUY = 0x44332611,
            CARD_LOCKED = 0x2A101C2E;
    private static final int CARD_RING = 0xCC5AE68C;       // liseré d'une carte réclamable

    // géométrie — aérée façon battlepass AAA (marge = celle du kit)
    private static final int LW = 140;              // colonne de gauche (nom de rangée)
    /** origine du BLOC TITRE dans le dossier (le kit place titre/sous-titre/contenu). */
    private static final int HEADER_Y_DY = 12;
    private static final int CARD_W = 90, CARD_GAP = 14, CARD_H = 100;
    private static final int ROW_GAP = 14;

    private static final Map<String, Text> TXT = new HashMap<>();
    private static Text ct(String s) { if (TXT.size() > 300) TXT.clear(); return TXT.computeIfAbsent(s, HarborUi::t); }

    private BattlePassUiPayload data;
    private long openedAt;
    private boolean captured;
    private int refreshTimer;
    private float scrollX, scrollTargetX;
    private String msg = "";
    private long msgAt;

    // ── états d'animation (lerpés, mis en cache) ──
    private float xpAnim = -1f;                       // fraction XP animée (-1 = non initialisée)
    private float[] cardHover = new float[0];         // 0→1 par cellule (survol), lissé
    private long claimFxAt = -9999;                   // instant du dernier éclat de réclamation
    private int claimFxRow = -1, claimFxTier = -1;    // cellule concernée

    private final List<int[]> zones = new ArrayList<>(64);   // x0,y0,x1,y1,action,arg(row*100+tier)
    private static final int A_CLAIM = 1, A_BUY_GOLD = 2, A_BUY_DIAMOND = 3;

    public BattlePassScreen(BattlePassUiPayload data) {
        super(Text.translatable("harbor.ui.battlepass.title"));
        this.data = data;
    }

    public void update(BattlePassUiPayload d) { this.data = d; }

    private int winW() { return Math.min(BASE_W, width - 20); }
    private int winH() { return Math.min(BASE_H, height - 20); }
    private int px() { return width / 2 - winW() / 2; }
    private int py() { return height / 2 - winH() / 2; }

    /** tableau de survol dimensionné 3×tierCount, réalloué seulement si besoin. */
    private void ensureAnimArrays() {
        int n = 3 * Math.max(0, data.tierCount());
        if (cardHover.length != n) cardHover = new float[n];
    }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        xpAnim = -1f;   // relance le remplissage animé de la barre XP
        if (!captured) {
            FrostedBackground.capture();
            captured = true;
            sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f);
        }
    }

    @Override
    public void tick() {
        if (++refreshTimer >= REFRESH_TICKS) { refreshTimer = 0; send((byte) 0, (byte) 0, (byte) 0); }
    }

    private void send(byte op, byte row, byte tier) {
        if (client != null && client.getNetworkHandler() != null)
            ClientPlayNetworking.send(new BattlePassActionPayload(op, row, tier));
    }

    private void act(byte op, byte row, byte tier, String feedback) {
        send(op, row, tier);
        msg = feedback; msgAt = Util.getMeasuringTimeMs();
        sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
    }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        ensureAnimArrays();

        int W = winW(), H = winH();
        long now = Util.getMeasuringTimeMs();
        float open = ease(MathHelper.clamp((now - openedAt) / 260f, 0f, 1f));
        int x = px(), y = py() + (int) ((1 - open) * 26);
        // défilement lissé (lerp de l'offset, pas de saut)
        scrollX += (scrollTargetX - scrollX) * MathHelper.clamp(delta * 0.45f, 0.06f, 1f);
        // pulsation partagée (halo des paliers réclamables)
        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.004);

        zones.clear();

        // ── corps du dossier ──
        HarborShaders.shadow(ctx, x + 2, y + 10, W, H, 16, 8f, FOLDER_SHADOW);
        HarborShaders.rrect(ctx, x, y, W, H, 16, FOLDER_BG, 0, 0, 0.10f);
        HarborShaders.embossTop(ctx, x, y, W, H, 16); // relief bombé du dossier
        HarborShaders.outline(ctx, x, y, W, H, 16, 1.2f, FOLDER_LINE);

        // ── en-tête : titre + saison + solde ──
        renderHeader(ctx, x, y, W, mouseX, mouseY);

        // ── zone défilable des paliers ──
        int cardsX = x + HarborLayout.PAD + LW;
        int cardsAreaW = W - 2 * HarborLayout.PAD - LW;
        // bloc titre du kit : titre à titleY, sous-titre en pied de bloc, contenu ensuite
        int rulerY = y + HEADER_Y_DY + HarborLayout.TITLE_BLOCK + 16;
        int rowsTop = rulerY + 18;

        int maxScroll = Math.max(0, data.tierCount() * (CARD_W + CARD_GAP) - cardsAreaW);
        scrollTargetX = MathHelper.clamp(scrollTargetX, 0, maxScroll);
        int sx = (int) scrollX;

        // règle des paliers + barre de progression XP (au-dessus des rangées)
        renderRuler(ctx, cardsX, rulerY, cardsAreaW, sx, open, delta);

        // scissor sur la zone de cartes (le nom de rangée reste visible à gauche)
        int scissorBottom = rowsTop + 3 * (CARD_H + ROW_GAP);
        ctx.enableScissor(cardsX, rowsTop, cardsX + cardsAreaW, scissorBottom);
        for (int row = 0; row < 3; row++) {
            int rowY = rowsTop + row * (CARD_H + ROW_GAP);
            renderRowCards(ctx, row, cardsX, rowY, cardsAreaW, sx, mouseX, mouseY, now, pulse, delta);
        }
        ctx.disableScissor();

        // colonnes de gauche (noms de rangée + boutons d'achat) — hors scissor
        for (int row = 0; row < 3; row++) {
            int rowY = rowsTop + row * (CARD_H + ROW_GAP);
            renderRowLabel(ctx, row, x + HarborLayout.PAD, rowY, mouseX, mouseY);
        }

        // message éphémère
        if (now - msgAt < 2600 && !msg.isEmpty())
            ctx.drawText(textRenderer, ct(msg), x + HarborLayout.PAD, y + H - 18,
                    HarborLayout.GREEN, false);

        super.render(ctx, mouseX, mouseY, delta);
    }

    private static float ease(float t) { return 1 - (1 - t) * (1 - t); }

    /** multiplie le canal alpha d'un ARGB par f∈[0,1] (pour fondus). */
    private static int mulA(int argb, float f) {
        int a = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    // ── en-tête ──────────────────────────────────────────────────────────
    private void renderHeader(DrawContext ctx, int x, int y, int W, int mouseX, int mouseY) {
        int hdr = y + HEADER_Y_DY;
        // solde CoinZ (pastille du kit, haut droite) — dessiné d'abord pour connaître
        // la largeur laissée au titre
        int balW = HarborLayout.badge(ctx, textRenderer, "⛃ " + fmt(data.coinz()) + " CoinZ",
                x + W - HarborLayout.PAD, HarborLayout.titleY(hdr), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(hdr),
                "BATTLEPASS", W - 2 * HarborLayout.PAD - balW - HarborLayout.GAP * 2, CREAM);
        ctx.drawText(textRenderer, ct(tr("harbor.ui.battlepass.season", data.season(), humanTime(data.secondsLeft()))),
                x + HarborLayout.PAD, hdr + HarborLayout.TITLE_BLOCK - 8, HarborLayout.SUBTLE, false);
    }

    // ── règle des paliers + progression XP ────────────────────────────────
    private void renderRuler(DrawContext ctx, int cardsX, int rulerY, int areaW, int sx,
                             float open, float delta) {
        // barre de fond
        HarborShaders.rrect(ctx, cardsX, rulerY + 4, areaW, 6, 3, RULER_BG);
        HarborShaders.embossInset(ctx, cardsX, rulerY + 4, areaW, 6, 3);   // piste creusée

        // fraction XP cible, remplie EN ANIMÉ à l'ouverture (lerp) puis suivie
        long totalXp = (long) data.tierCount() * data.xpPerTier();
        float target = totalXp <= 0 ? 0 : MathHelper.clamp(data.xp() / (float) totalXp, 0f, 1f);
        if (xpAnim < 0f) xpAnim = 0f;
        xpAnim += (target * open - xpAnim) * MathHelper.clamp(delta * 0.18f, 0.03f, 1f);
        float frac = MathHelper.clamp(xpAnim, 0f, 1f);

        // la barre suit les colonnes défilées : on la dessine sous scissor
        ctx.enableScissor(cardsX, rulerY, cardsX + areaW, rulerY + 18);
        int fullW = data.tierCount() * (CARD_W + CARD_GAP) - CARD_GAP;
        HarborShaders.rrect(ctx, cardsX - sx, rulerY + 4, Math.max(1, fullW * frac), 6, 3, HarborLayout.GREEN, 0.4f, 0f);
        // pastilles de palier
        for (int t = 0; t < data.tierCount(); t++) {
            int cx = cardsX - sx + t * (CARD_W + CARD_GAP) + CARD_W / 2;
            boolean reached = t < data.tier();
            HarborShaders.rrect(ctx, cx - 8, rulerY - 1, 16, 15, 7,
                    reached ? HarborLayout.GREEN : PIP_OFF);
        }
        ctx.disableScissor();
        // numéros de palier (texte, pass séparée)
        ctx.enableScissor(cardsX, rulerY, cardsX + areaW, rulerY + 18);
        for (int t = 0; t < data.tierCount(); t++) {
            int cx = cardsX - sx + t * (CARD_W + CARD_GAP) + CARD_W / 2;
            boolean reached = t < data.tier();
            HarborLayout.label(ctx, textRenderer, ct(String.valueOf(t + 1)), cx - 8, rulerY - 1, 16, 15,
                    reached ? HarborLayout.NAVY : TEXT_OFF);
        }
        ctx.disableScissor();
    }

    // ── colonne de gauche d'une rangée ────────────────────────────────────
    private void renderRowLabel(DrawContext ctx, int row, int lx, int rowY, int mouseX, int mouseY) {
        int accent = row == 0 ? ROW_FREE : row == 1 ? ROW_GOLD : ROW_DIAMOND;
        boolean owned = row == 0 || (row == 1 ? data.ownedGold() : data.ownedDiamond());
        HarborShaders.shadow(ctx, lx + 1, rowY + 3, LW - 12, CARD_H - 2, 12, 5f, FOLDER_SHADOW);
        HarborShaders.rrect(ctx, lx, rowY, LW - 10, CARD_H, 12, HarborLayout.PANEL_BG);
        HarborShaders.embossTop(ctx, lx, rowY, LW - 10, CARD_H, 12);
        HarborShaders.rrect(ctx, lx, rowY, 5, CARD_H, 3, accent);
        // nom de rangée : clamp anti-débordement du kit (la fonte display est large)
        HarborLayout.title(ctx, textRenderer, lx + 14, rowY + 14, tr(ROW_KEYS[row]),
                LW - 34, accent | 0xFF000000);

        if (owned) {
            ctx.drawText(textRenderer, ct(row == 0 ? tr("harbor.ui.battlepass.free_for_all") : tr("harbor.ui.battlepass.unlocked")),
                    lx + 14, rowY + 44, HarborLayout.SUBTLE, false);
        } else {
            int price = row == 1 ? data.goldPrice() : data.diamondPrice();
            int bw = LW - 38, by = rowY + CARD_H - 32;
            boolean canPay = data.coinz() >= price;
            boolean hov = HarborLayout.hit(mouseX, mouseY, lx + 14, by, bw, HarborLayout.BTN_H);
            ctx.drawText(textRenderer, ct(tr("harbor.ui.battlepass.unlock_row")), lx + 14, rowY + 44,
                    HarborLayout.SUBTLE, false);
            // bouton du kit : survol + état désactivé uniformes
            HarborLayout.button(ctx, textRenderer, lx + 14, by, bw, HarborLayout.BTN_H,
                    ct("⛃ " + price), hov, canPay, accent | 0xFF000000);
            zones.add(new int[]{lx + 14, by, lx + 14 + bw, by + HarborLayout.BTN_H,
                    row == 1 ? A_BUY_GOLD : A_BUY_DIAMOND, 0});
        }
    }

    // ── cartes d'une rangée (passes séparées : formes → items → texte) ─────
    private void renderRowCards(DrawContext ctx, int row, int cardsX, int rowY, int areaW, int sx,
                                int mouseX, int mouseY, long now, float pulse, float delta) {
        int base = row * data.tierCount();
        float hoverLerp = MathHelper.clamp(delta * 0.35f, 0.08f, 1f);

        // pass 1 : formes (halos → fonds → contours → éclats)
        for (int t = 0; t < data.tierCount(); t++) {
            int cx = cardsX + t * (CARD_W + CARD_GAP) - sx;
            if (cx + CARD_W < cardsX || cx > cardsX + areaW) continue;
            var cell = data.cells().get(base + t);
            byte st = cell.state();
            int idx = base + t;

            // apparition en cascade (fade + léger slide vers le haut)
            float ap = ease(MathHelper.clamp((now - openedAt - 90 - t * 26f) / 210f, 0f, 1f));
            int dy = (int) ((1f - ap) * 12f);
            int cardY = rowY + dy;

            boolean hov = mouseX >= cx && mouseX <= cx + CARD_W && mouseY >= rowY && mouseY <= rowY + CARD_H;
            // survol : scale-up lissé mis en cache
            cardHover[idx] += ((hov ? 1f : 0f) - cardHover[idx]) * hoverLerp;
            float grow = cardHover[idx] * 0.05f;                 // jusqu'à +5 %
            int gw = (int) (CARD_W * grow), gh = (int) (CARD_H * grow);
            int dxg = gw / 2, dyg = gh / 2;
            int rx = cx - dxg, ryv = cardY - dyg, rw = CARD_W + gw, rh = CARD_H + gh;

            // halo pulsant sur les cartes réclamables (attire l'œil)
            if (st == 1) {
                float h = (0.28f + pulse * 0.32f) * ap;
                HarborShaders.rrect(ctx, rx - 4, ryv - 4, rw + 8, rh + 8, 14, mulA(HarborLayout.GREEN, h));
            }
            // glow d'accent au survol
            if (cardHover[idx] > 0.02f)
                HarborShaders.rrect(ctx, rx - 3, ryv - 3, rw + 6, rh + 6, 13,
                        mulA(HarborLayout.GREEN, cardHover[idx] * 0.30f * ap));

            int bg = switch (st) {
                case 1 -> hov ? CARD_CLAIM_HOVER : CARD_CLAIM;  // réclamable
                case 2 -> CARD_CLAIMED;                          // réclamé
                case 3 -> CARD_TO_BUY;                           // atteint, rangée à acheter
                default -> CARD_LOCKED;                          // verrouillé
            };
            HarborShaders.rrect(ctx, rx, ryv, rw, rh, 11, mulA(bg, ap));
            HarborShaders.embossTop(ctx, rx, ryv, rw, rh, 11); // carte bombée
            if (st == 1) HarborShaders.outline(ctx, rx, ryv, rw, rh, 11, 1.4f, mulA(CARD_RING, ap));
            if (st == 2) HarborShaders.outline(ctx, rx, ryv, rw, rh, 11, 1.0f, mulA(CARD_CLAIM, ap));

            // éclat SDF à la réclamation (anneau qui s'étend puis s'estompe)
            if (claimFxRow == row && claimFxTier == t) {
                float k = (now - claimFxAt) / 420f;
                if (k >= 0f && k <= 1f) {
                    float e = ease(k), spread = e * 16f, a = (1f - e);
                    HarborShaders.rrect(ctx, rx - spread, ryv - spread, rw + spread * 2, rh + spread * 2,
                            11 + spread, mulA(HarborLayout.GREEN, a * 0.55f), 1.6f, 1.6f);
                }
            }

            if (st == 1) zones.add(new int[]{cx, rowY, cx + CARD_W, rowY + CARD_H, A_CLAIM, row * 100 + t});
        }

        // pass 2 : items
        for (int t = 0; t < data.tierCount(); t++) {
            int cx = cardsX + t * (CARD_W + CARD_GAP) - sx;
            if (cx + CARD_W < cardsX || cx > cardsX + areaW) continue;
            float ap = ease(MathHelper.clamp((now - openedAt - 90 - t * 26f) / 210f, 0f, 1f));
            if (ap < 0.35f) continue;
            int cardY = rowY + (int) ((1f - ap) * 12f);
            var cell = data.cells().get(base + t);
            ItemStack icon = cell.icon();
            if (!icon.isEmpty()) ctx.drawItem(icon, cx + CARD_W / 2 - 8, cardY + 20);
        }

        // pass 3 : textes + overlays d'état
        for (int t = 0; t < data.tierCount(); t++) {
            int cx = cardsX + t * (CARD_W + CARD_GAP) - sx;
            if (cx + CARD_W < cardsX || cx > cardsX + areaW) continue;
            float ap = ease(MathHelper.clamp((now - openedAt - 90 - t * 26f) / 210f, 0f, 1f));
            if (ap < 0.35f) continue;
            int cardY = rowY + (int) ((1f - ap) * 12f);
            var cell = data.cells().get(base + t);
            ItemStack icon = cell.icon();
            if (!icon.isEmpty() && icon.getCount() > 1)
                ctx.drawItemInSlot(textRenderer, icon, cx + CARD_W / 2 - 8, cardY + 20);
            byte st = cell.state();
            // libellé MESURÉ puis tronqué à la largeur de carte (plus de coupe au 13e char)
            String label = trim(cell.label(), CARD_W - 12);
            int tc = st == 0 ? TEXT_OFF : st == 2 ? TEXT_DONE : CREAM;
            HarborLayout.label(ctx, textRenderer, ct(label), cx, cardY + 44, CARD_W,
                    HarborLayout.TEXT_H, mulA(tc, ap));
            String tag = switch (st) {
                case 1 -> tr("harbor.ui.battlepass.claim");
                case 2 -> tr("harbor.ui.battlepass.claimed");
                case 3 -> tr("harbor.ui.battlepass.locked_buy");
                default -> "§8🔒";
            };
            HarborLayout.label(ctx, textRenderer, ct(tag), cx, cardY + CARD_H - 20, CARD_W,
                    HarborLayout.TEXT_H, mulA(CREAM, ap));
        }
    }

    // ── interactions ──────────────────────────────────────────────────────
    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : zones) {
            if (mx < z[0] || mx > z[2] || my < z[1] || my > z[3]) continue;
            switch (z[4]) {
                case A_CLAIM -> {
                    int row = z[5] / 100, tier = z[5] % 100;
                    claimFxAt = Util.getMeasuringTimeMs(); claimFxRow = row; claimFxTier = tier;
                    act((byte) 3, (byte) row, (byte) tier, tr("harbor.ui.battlepass.msg.claimed"));
                }
                case A_BUY_GOLD -> act((byte) 1, (byte) 1, (byte) 0, tr("harbor.ui.battlepass.msg.buy_gold"));
                case A_BUY_DIAMOND -> act((byte) 2, (byte) 2, (byte) 0, tr("harbor.ui.battlepass.msg.buy_diamond"));
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTargetX -= (float) vy * (CARD_W + CARD_GAP);
        return true;
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }

    // ── utilitaires ────────────────────────────────────────────────────────
    /** tronque un libellé à une largeur en PIXELS (fonte smooth) + « … ». */
    private String trim(String s, int maxW) {
        if (textRenderer.getWidth(ct(s)) <= maxW) return s;
        return textRenderer.trimToWidth(s, Math.max(8, maxW - 6)) + "…";
    }

    private static String fmt(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) { b.append(s.charAt(i)); if (++c % 3 == 0 && i > 0) b.append(' '); }
        return b.reverse().toString();
    }

    private static String humanTime(int seconds) {
        if (seconds <= 0) return "0j";
        long d = seconds / 86400, h = (seconds % 86400) / 3600;
        if (d > 0) return d + "j " + h + "h";
        long m = (seconds % 3600) / 60;
        return h + "h " + m + "m";
    }
}
