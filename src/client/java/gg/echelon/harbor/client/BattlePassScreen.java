package gg.echelon.harbor.client;

import gg.echelon.harbor.network.BattlePassActionPayload;
import gg.echelon.harbor.network.BattlePassUiPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;
import static gg.echelon.harbor.client.HarborUi.tr;

/**
 * /battlepass — PASS DE COMBAT 90 niveaux sur l'asset de la direction
 * ({@code textures/gui/bp/bp.png}, panneau paysage crème + carte brune +
 * wordmark « PASS DE COMBAT » à banderole rouge). Exception DA assumée, comme
 * {@link KitsScreen} / {@link RaftScreen} : panneau = drawTexture au ratio
 * natif, textes/cases/surbrillances = kit HarborShaders.
 *
 * <p>PISTE HORIZONTALE façon Fortnite : 90 colonnes (une par niveau),
 * 3 rangées (DIAMANT en haut, OR au milieu, NORMALE en bas), défilement à la
 * molette ET au glisser (clic-sur-relâche avec seuil : un drag n'est jamais un
 * clic), clipping strict, ruban de progression rouge + marqueur du niveau
 * courant sur la règle, et SAUT au niveau courant à l'ouverture.
 *
 * <p>États d'une case : réclamable (verte, halo pulsant, clic → réclame),
 * réclamée (assombrie + ✔), voie non achetée (ambrée + 🔒), future (neutre).
 * Tooltip vanilla au survol (libellé de la récompense).
 *
 * <p>Wordmark JAMAIS recouvert : re-blit FINAL de sa seule boîte source
 * (leçon /kits), pas de la bande entière — l'en-tête vit à ses côtés.
 * Passes jamais entrelacées (formes → draw() → items → draw() → texte) et
 * ZÉRO allocation par frame : tous les Text sont mis en cache à la réception
 * du payload (toutes les 2 s), jamais dans render(). Seules les colonnes
 * visibles sont rendues.
 */
public class BattlePassScreen extends Screen {

    // ── ASSET (mesures pixel de bp.png — NE PAS ré-estimer) ──────────────
    private static final Identifier TEX = Identifier.of("harbor", "textures/gui/bp/bp.png");
    private static final int IMG_W = 2950, IMG_H = 1960;
    /** carte intérieure brun clair, en pixels SOURCE. */
    private static final float CARD_L = 492, CARD_T = 626, CARD_R = 2456, CARD_B = 1673;
    /** boîte du wordmark + banderole (mesuré 1046..1910 × 284..732, avec marge). */
    private static final float WM_L = 990, WM_T = 284, WM_R = 1966, WM_B = 762;

    // ── encres sur la carte brune (186,138,98) ───────────────────────────
    private static final int CREAM = 0xFFF6E9CC;         // texte principal
    private static final int CREAM_SOFT = 0xCCEADFC2;    // texte secondaire
    private static final int INK = 0xFF3A2417;           // brun d'encre (sur crème)
    private static final int RED = 0xFFA61E1C;           // rouge banderole (ruban de progression)
    private static final int TRACK_BG = 0x50321F12;      // piste de la règle
    private static final int CELL_FUTURE = 0xFF9C7350;   // case pas encore atteinte
    private static final int CELL_CLAIM = 0xFF2E8B57, CELL_CLAIM_HOV = 0xFF37A468;
    private static final int CELL_CLAIMED = 0xFF6B5036;  // réclamée (assombrie)
    private static final int CELL_TO_BUY = 0xFF8A6A33;   // atteinte, voie à acheter
    private static final int RING_CLAIM = 0xE6BFF2C8;    // liseré réclamable
    private static final int ROW_FREE = 0xFF7C9A62, ROW_GOLD = 0xFFE0A93F, ROW_DIAMOND = 0xFF9B6FE8;

    /** ordre d'affichage haut→bas : DIAMANT, OR, NORMALE. */
    private static final int[] ROW_ORDER = {2, 1, 0};
    private static final String[] ROW_KEYS = {"harbor.ui.battlepass.row.free",
            "harbor.ui.battlepass.row.gold", "harbor.ui.battlepass.row.diamond"};

    private static final int REFRESH_TICKS = 40;

    // ── état serveur ─────────────────────────────────────────────────────
    private BattlePassUiPayload data;

    // ── caches (reconstruits à CHAQUE payload, jamais par frame) ─────────
    private ItemStack[] icon = new ItemStack[0];
    private byte[] state = new byte[0];
    private Text[] cellLabel = new Text[0];
    private Text levelText, xpText, timeText, goldBal, coinzBal;
    private Text btnGoldText, btnDiamondText, rowFree, rowGold, rowDiamond;
    private long timeKey = Long.MIN_VALUE;
    /** numéros 1..90, remplis paresseusement, partagés entre frames. */
    private final Text[] num = new Text[91];
    private Text numOf(int n) { if (num[n] == null) num[n] = t(String.valueOf(n)); return num[n]; }
    private static final Text CHECK = Text.literal("§a✔"), LOCK = Text.literal("🔒");

    // ── animation / défilement ───────────────────────────────────────────
    private long openedAt;
    private boolean opened;
    private float scrollX, scrollTargetX;
    private boolean needJump = true;            // saute au niveau courant à l'ouverture
    private int refreshTimer;
    private float[] hover = new float[0];
    private long claimFxAt = -9999;
    private int claimFxIdx = -1;

    // ── interactions clic/drag ───────────────────────────────────────────
    /** zones cliquables {x0,y0,x1,y1,action,arg} recalculées par frame. */
    private final List<int[]> zones = new ArrayList<>(48);
    private static final int A_CLAIM = 1, A_BUY_GOLD = 2, A_BUY_DIAMOND = 3;
    private int[] trackRect;                    // zone de la piste (drag)
    private boolean dragging;
    private double dragAccum;
    private int[] pressedZone;
    private Text tooltipText;                   // libellé de la case survolée (rendu final)

    public BattlePassScreen(BattlePassUiPayload data) {
        super(Text.translatable("harbor.ui.battlepass.title"));
        apply(data);
    }

    /** rafraîchi par le serveur (ouverture, achat, réclamation, tick 2 s). */
    public void update(BattlePassUiPayload d) { apply(d); }

    // ══ CACHES ════════════════════════════════════════════════════════════

    private void apply(BattlePassUiPayload d) {
        this.data = d;
        int n = d.cells().size();
        if (icon.length != n) { icon = new ItemStack[n]; state = new byte[n]; cellLabel = new Text[n]; }
        if (hover.length != n) hover = new float[n];
        for (int i = 0; i < n; i++) {
            var c = d.cells().get(i);
            int idx = c.row() * d.tierCount() + c.tier();
            icon[idx] = c.icon();
            state[idx] = c.state();
            cellLabel[idx] = t(c.label());
        }
        boolean done = d.tier() >= d.tierCount();
        levelText = HarborUi.bold(t(tr("harbor.ui.battlepass.level",
                Math.min(d.tier() + 1, d.tierCount()))));
        xpText = t(done ? tr("harbor.ui.battlepass.done")
                : fmt(d.xpInto()) + " / " + fmt(d.xpNeed()) + " XP");
        goldBal = t("⛃ " + fmt(d.gold()));
        coinzBal = t(fmt(d.coinz()));   // le ❖ est remplacé par le blit de CoinIcon
        btnGoldText = HarborUi.bold(t(d.ownedGold()
                ? "✔ " + tr(ROW_KEYS[1])
                : tr("harbor.ui.battlepass.buy_gold_btn", fmt(d.goldPrice()))));
        btnDiamondText = HarborUi.bold(t(d.ownedDiamond()
                ? "✔ " + tr(ROW_KEYS[2])
                : tr("harbor.ui.battlepass.buy_diamond_btn", fmt(d.diamondPrice()))));
        if (rowFree == null) {
            rowFree = HarborUi.bold(t(tr(ROW_KEYS[0])));
            rowGold = HarborUi.bold(t(tr(ROW_KEYS[1])));
            rowDiamond = HarborUi.bold(t(tr(ROW_KEYS[2])));
        }
        timeKey = Long.MIN_VALUE;   // force le recalcul du temps restant
    }

    private Text timeText(int secondsLeft) {
        long key = secondsLeft / 60;   // change 1×/min, pas 1×/frame
        if (timeText == null || timeKey != key) {
            timeKey = key;
            timeText = t(tr("harbor.ui.battlepass.season", data.season(), human(secondsLeft)));
        }
        return timeText;
    }

    private static String human(int seconds) {
        if (seconds <= 0) return "0j";
        long d = seconds / 86400, h = (seconds % 86400) / 3600;
        if (d > 0) return d + "j " + h + "h";
        long m = (seconds % 3600) / 60;
        return h + "h " + m + "m";
    }

    private static String fmt(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) { b.append(s.charAt(i)); if (++c % 3 == 0 && i > 0) b.append(' '); }
        return b.reverse().toString();
    }

    // ══ CYCLE DE VIE ══════════════════════════════════════════════════════

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
        if (!opened) {
            opened = true;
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

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    // ══ RENDU ═════════════════════════════════════════════════════════════

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // layer sombre en fondu (~150 ms, gabarit /kits /loto)
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau bp.png centré, ÉCHELLE PARTAGÉE des panneaux du mod ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) ((height - dh) * 0.5f);
        ctx.drawTexture(TEX, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // carte intérieure + boîte du wordmark, en coordonnées écran
        int ix = dx + (int) (CARD_L * s), iy = dy + (int) (CARD_T * s);
        int iw = (int) ((CARD_R - CARD_L) * s), ih = (int) ((CARD_B - CARD_T) * s);
        int wmL = dx + (int) (WM_L * s), wmR = dx + (int) (WM_R * s), wmB = dy + (int) (WM_B * s);
        int pad = Math.max(5, iw / 48);

        zones.clear();
        tooltipText = null;

        // ── EN-TÊTE : niveau + jauge à gauche, saison + soldes à droite,
        //    de part et d'autre du wordmark (jamais dessous) ──
        renderHeader(ctx, ix, iy, iw, pad, wmL, wmR);

        // ── boutons d'achat de voie, sous la banderole ──
        int btnH = 16;
        int btnY = Math.max(wmB + 3, iy + 4);
        renderBuyButtons(ctx, ix, iw, pad, btnY, btnH, mouseX, mouseY);

        // ── PISTE : règle des niveaux + 3 rangées défilantes ──
        int trackTop = btnY + btnH + 6;
        int trackBot = iy + ih - pad;
        renderTrack(ctx, ix, iw, pad, trackTop, trackBot, mouseX, mouseY, now, delta);

        super.render(ctx, mouseX, mouseY, delta);

        // ── wordmark « PASS DE COMBAT » : re-blit FINAL de sa boîte source —
        //    il ne peut jamais être recouvert (leçon /raft, /kits) ──
        ctx.drawTexture(TEX, wmL, dy + (int) (WM_T * s), wmR - wmL, wmB - dy - (int) (WM_T * s),
                WM_L, WM_T, (int) (WM_R - WM_L), (int) (WM_B - WM_T), IMG_W, IMG_H);

        // ── tooltip vanilla de la case survolée : tout à la fin ──
        if (tooltipText != null) ctx.drawTooltip(textRenderer, tooltipText, mouseX, mouseY);
    }

    private void renderHeader(DrawContext ctx, int ix, int iy, int iw, int pad, int wmL, int wmR) {
        int lx = ix + pad, lw = wmL - lx - pad;
        int hy = iy + 5;
        // gauche : NIVEAU n + jauge d'XP vers le suivant
        ctx.drawText(textRenderer, levelText, lx, hy, CREAM, true);
        int barY = hy + 12, barH = 6;
        if (lw > 30) {
            HarborShaders.rrect(ctx, lx, barY, lw, barH, barH / 2f, TRACK_BG);
            float frac = data.xpNeed() <= 0 ? 1f
                    : MathHelper.clamp(data.xpInto() / (float) data.xpNeed(), 0f, 1f);
            HarborShaders.rrect(ctx, lx, barY, Math.max((int) (lw * frac), barH), barH, barH / 2f, RED);
            ctx.drawText(textRenderer, xpText, lx, barY + barH + 3, CREAM_SOFT, false);
        }
        // droite : temps de saison restant + les deux soldes
        int rx = wmR + pad, rw = ix + iw - pad - rx;
        if (rw > 40) {
            Text tt = timeText(data.secondsLeft());
            ctx.drawText(textRenderer, tt, ix + iw - pad - textRenderer.getWidth(tt), hy, CREAM_SOFT, false);
            int gw = textRenderer.getWidth(goldBal);
            // le solde CoinZ = pièce blittée + chiffre ; la pièce est une texture
            // au milieu de la passe texte → encadrée par ctx.draw().
            int cw = textRenderer.getWidth(coinzBal) + CoinIcon.ADVANCE;
            ctx.drawText(textRenderer, goldBal, ix + iw - pad - cw - 10 - gw, hy + 13, ROW_GOLD, true);
            ctx.draw();
            CoinIcon.inline(ctx, ix + iw - pad - cw, hy + 13, 9);
            ctx.draw();
            ctx.drawText(textRenderer, coinzBal, ix + iw - pad - cw + CoinIcon.ADVANCE, hy + 13, ROW_DIAMOND, true);
        }
    }

    private void renderBuyButtons(DrawContext ctx, int ix, int iw, int pad, int by, int bh,
                                  int mouseX, int mouseY) {
        int bw = Math.min(170, (iw - 3 * pad) / 2);
        int total = bw * 2 + pad;
        int bx = ix + (iw - total) / 2;
        drawBuyButton(ctx, bx, by, bw, bh, btnGoldText, ROW_GOLD,
                data.ownedGold(), data.gold() >= data.goldPrice(), A_BUY_GOLD, mouseX, mouseY);
        drawBuyButton(ctx, bx + bw + pad, by, bw, bh, btnDiamondText, ROW_DIAMOND,
                data.ownedDiamond(), data.coinz() >= data.diamondPrice(), A_BUY_DIAMOND, mouseX, mouseY);
    }

    /** bouton d'achat : accent de voie, grisé si possédé ou solde insuffisant. */
    private void drawBuyButton(DrawContext ctx, int x, int y, int w, int h, Text label,
                               int accent, boolean owned, boolean canPay, int action,
                               int mouseX, int mouseY) {
        boolean enabled = !owned && canPay;
        boolean hov = enabled && HarborLayout.hit(mouseX, mouseY, x, y, w, h);
        int bg = owned ? 0xFF6B5036 : enabled ? accent : 0x887A5A40;
        HarborShaders.rrect(ctx, x, y, w, h, 5, bg);
        if (hov) HarborShaders.rrect(ctx, x + 1, y + 1, w - 2, h - 2, 4, 0x33FFFFFF);
        HarborShaders.outline(ctx, x, y, w, h, 5, 1.1f, owned ? 0x66F6E9CC : 0xAA3A2417);
        // libellé centré, réduit si besoin
        float sc = Math.min(1f, (w - 8) / (float) Math.max(1, textRenderer.getWidth(label)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x + w / 2f, y + h / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, label, -textRenderer.getWidth(label) / 2,
                -textRenderer.fontHeight / 2, enabled ? INK : owned ? CREAM_SOFT : 0xAAEADFC2, false);
        ctx.getMatrices().pop();
        if (enabled) zones.add(new int[]{x, y, x + w, y + h, action, 0});
    }

    // ── la piste : règle + 3 rangées, défilement partagé ──────────────────
    private void renderTrack(DrawContext ctx, int ix, int iw, int pad, int top, int bot,
                             int mouseX, int mouseY, long now, float delta) {
        int lblW = MathHelper.clamp(iw / 9, 42, 60);
        int cellsX = ix + pad + lblW + 4;
        int cellsW = ix + iw - pad - cellsX;
        int rulH = 15, rowGap = 4;
        int rowH = (bot - top - rulH - 4 - 2 * rowGap) / 3;
        int colW = MathHelper.clamp(rowH - 4, 34, 60), colGap = 5;
        int step = colW + colGap;
        int tc = data.tierCount();

        int maxScroll = Math.max(0, tc * step - colGap - cellsW);
        // SAUT au niveau courant à l'ouverture (placé à ~1/3 de la fenêtre)
        if (needJump) {
            needJump = false;
            scrollTargetX = MathHelper.clamp(data.tier() * step - cellsW / 3f, 0, maxScroll);
            scrollX = scrollTargetX;
        }
        scrollTargetX = MathHelper.clamp(scrollTargetX, 0, maxScroll);
        scrollX += (scrollTargetX - scrollX) * MathHelper.clamp(delta * 0.5f, 0.08f, 1f);
        int sx = (int) scrollX;
        trackRect = new int[]{cellsX, top, cellsX + cellsW, bot};

        int first = Math.max(0, sx / step);
        int last = Math.min(tc - 1, (sx + cellsW) / step + 1);
        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.004);
        float hoverLerp = MathHelper.clamp(delta * 0.35f, 0.08f, 1f);
        int rowsTop = top + rulH + 4;

        // ── règle : piste, ruban de progression rouge, curseur ──
        ctx.enableScissor(cellsX, top, cellsX + cellsW, bot);
        HarborShaders.rrect(ctx, cellsX - sx, top + 4, tc * step - colGap, 6, 3, TRACK_BG);
        float prog = data.tier() + (data.xpNeed() <= 0 ? 0f
                : MathHelper.clamp(data.xpInto() / (float) data.xpNeed(), 0f, 1f));
        int fillW = (int) (prog * step);
        if (fillW > 0)
            HarborShaders.rrect(ctx, cellsX - sx, top + 4, Math.min(fillW, tc * step - colGap), 6, 3, RED);
        HarborShaders.rrect(ctx, cellsX - sx + fillW - 1, top + 1, 3, 12, 1.5f, CREAM);

        // ── PASSE 1 : formes (pips de la règle + cases des 3 rangées) ──
        for (int t = first; t <= last; t++) {
            int cx = cellsX + t * step - sx;
            boolean reached = t < data.tier();
            boolean current = t == data.tier();
            HarborShaders.rrect(ctx, cx + colW / 2 - 8, top - 1, 16, 13, 6,
                    current ? CREAM : reached ? RED : 0x66321F12);
            for (int r = 0; r < 3; r++) {
                int row = ROW_ORDER[r];
                int cy = rowsTop + r * (rowH + rowGap);
                int idx = row * tc + t;
                byte st = state[idx];
                boolean hov = mouseX >= cx && mouseX < cx + colW && mouseY >= cy && mouseY < cy + rowH
                        && mouseX >= cellsX && mouseX <= cellsX + cellsW;
                hover[idx] += ((hov ? 1f : 0f) - hover[idx]) * hoverLerp;
                // halo pulsant : la case est réclamable, attire l'œil
                if (st == 1) {
                    float h = 0.25f + pulse * 0.30f;
                    HarborShaders.rrect(ctx, cx - 3, cy - 3, colW + 6, rowH + 6, 9, mulA(RING_CLAIM, h));
                }
                int bg = switch (st) {
                    case 1 -> hov ? CELL_CLAIM_HOV : CELL_CLAIM;
                    case 2 -> CELL_CLAIMED;
                    case 3 -> CELL_TO_BUY;
                    default -> CELL_FUTURE;
                };
                HarborShaders.rrect(ctx, cx, cy, colW, rowH, 6, bg);
                if (hover[idx] > 0.03f)
                    HarborShaders.rrect(ctx, cx, cy, colW, rowH, 6, mulA(0x66FFFFFF, hover[idx] * 0.5f));
                if (st == 1) HarborShaders.outline(ctx, cx, cy, colW, rowH, 6, 1.2f, RING_CLAIM);
                // éclat SDF à la réclamation (anneau qui s'étend puis s'estompe)
                if (claimFxIdx == idx) {
                    float k = (now - claimFxAt) / 420f;
                    if (k >= 0f && k <= 1f) {
                        float e = 1 - (1 - k) * (1 - k), spread = e * 12f;
                        HarborShaders.rrect(ctx, cx - spread, cy - spread,
                                colW + spread * 2, rowH + spread * 2, 6 + spread,
                                mulA(RING_CLAIM, (1f - e) * 0.55f), 1.5f, 1.5f);
                    }
                }
                if (st == 1 && hov) zones.add(new int[]{cx, cy, cx + colW, cy + rowH, A_CLAIM, row * 100 + t});
                if (hov) tooltipText = cellLabel[idx];
            }
        }
        ctx.draw();

        // ── PASSE 2 : items ──
        for (int t = first; t <= last; t++) {
            int cx = cellsX + t * step - sx;
            for (int r = 0; r < 3; r++) {
                int row = ROW_ORDER[r];
                int cy = rowsTop + r * (rowH + rowGap);
                ItemStack ic = icon[row * tc + t];
                if (ic != null && !ic.isEmpty())
                    ctx.drawItem(ic, cx + colW / 2 - 8, cy + (rowH - 16) / 2 - 2);
            }
        }
        ctx.draw();

        // ── PASSE 3 : textes (numéros, quantités, ✔ / 🔒) ──
        for (int t = first; t <= last; t++) {
            int cx = cellsX + t * step - sx;
            boolean reached = t < data.tier();
            boolean current = t == data.tier();
            HarborLayout.label(ctx, textRenderer, numOf(t + 1), cx + colW / 2 - 8, top - 2, 16, 13,
                    current ? RED : reached ? CREAM : 0xCCD9C6A0);
            for (int r = 0; r < 3; r++) {
                int row = ROW_ORDER[r];
                int cy = rowsTop + r * (rowH + rowGap);
                int idx = row * tc + t;
                ItemStack ic = icon[idx];
                if (ic != null && !ic.isEmpty() && ic.getCount() > 1)
                    ctx.drawItemInSlot(textRenderer, ic, cx + colW / 2 - 8, cy + (rowH - 16) / 2 - 2);
                byte st = state[idx];
                if (st == 2) ctx.drawText(textRenderer, CHECK, cx + colW - 9, cy + 2, CREAM, true);
                else if (st == 3) ctx.drawText(textRenderer, LOCK, cx + colW - 11, cy + 2, CREAM, true);
            }
        }
        ctx.disableScissor();

        // ── colonne de gauche : plaques des 3 voies (hors scissor) ──
        for (int r = 0; r < 3; r++) {
            int row = ROW_ORDER[r];
            int cy = rowsTop + r * (rowH + rowGap);
            int accent = row == 0 ? ROW_FREE : row == 1 ? ROW_GOLD : ROW_DIAMOND;
            boolean owned = row == 0 || (row == 1 ? data.ownedGold() : data.ownedDiamond());
            HarborShaders.rrect(ctx, ix + pad, cy, lblW, rowH, 6, owned ? accent : 0xAA6B5036);
            HarborShaders.outline(ctx, ix + pad, cy, lblW, rowH, 6, 1.0f, 0x883A2417);
            Text name = row == 0 ? rowFree : row == 1 ? rowGold : rowDiamond;
            float sc = Math.min(1f, (lblW - 6) / (float) Math.max(1, textRenderer.getWidth(name)));
            ctx.getMatrices().push();
            ctx.getMatrices().translate(ix + pad + lblW / 2f, cy + rowH / 2f - (owned ? 0 : 4), 0);
            ctx.getMatrices().scale(sc, sc, 1f);
            ctx.drawText(textRenderer, name, -textRenderer.getWidth(name) / 2,
                    -textRenderer.fontHeight / 2, owned ? INK : CREAM_SOFT, false);
            ctx.getMatrices().pop();
            if (!owned) HarborLayout.label(ctx, textRenderer, LOCK, ix + pad, cy + rowH / 2 + 1,
                    lblW, 12, CREAM_SOFT);
        }
    }

    /** multiplie le canal alpha d'un ARGB par f∈[0,1]. */
    private static int mulA(int argb, float f) {
        int a = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(f, 0f, 1f));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    // ══ ENTRÉES : molette + glisser + clic-sur-relâche ════════════════════

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTargetX -= (float) vy * 46f;
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        pressedZone = null;
        dragAccum = 0;
        for (int[] z : zones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) { pressedZone = z; break; }
        }
        if (trackRect != null && mx >= trackRect[0] && mx <= trackRect[2]
                && my >= trackRect[1] && my <= trackRect[3]) {
            dragging = true;   // le drag démarre ; le clic n'agira qu'au relâcher
            return true;
        }
        if (pressedZone != null) return true;
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double ddx, double ddy) {
        if (dragging) {
            dragAccum += Math.abs(ddx);
            scrollX = scrollTargetX = Math.max(0, scrollTargetX - (float) ddx);
            return true;
        }
        return super.mouseDragged(mx, my, button, ddx, ddy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        boolean wasDrag = dragging && dragAccum > 5;
        dragging = false;
        int[] z = pressedZone;
        pressedZone = null;
        if (z != null && !wasDrag
                && mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
            switch (z[4]) {
                case A_CLAIM -> {
                    int row = z[5] / 100, tier = z[5] % 100;
                    claimFxAt = Util.getMeasuringTimeMs();
                    claimFxIdx = row * data.tierCount() + tier;
                    sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.2f);
                    send((byte) 3, (byte) row, (byte) tier);
                }
                case A_BUY_GOLD -> { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f); send((byte) 1, (byte) 1, (byte) 0); }
                case A_BUY_DIAMOND -> { sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.2f); send((byte) 2, (byte) 2, (byte) 0); }
            }
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
