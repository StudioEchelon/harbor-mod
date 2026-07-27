package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Gold;
import gg.echelon.harbor.network.LotoActionPayload;
import gg.echelon.harbor.network.LotoDrawPayload;
import gg.echelon.harbor.network.LotoStatePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LOTO — écran client du bingo français (/loto). Exception DA assumée :
 * le panneau, le bouton large et la case carrée sont les PNG dessinés par
 * la direction ({@code textures/gui/loto/}) rendus via drawTexture ; les
 * textes, pastilles et surbrillances restent sur le kit HarborUi/rrect.
 *
 * <p>Tout l'état vient du serveur ({@link LotoStatePayload} complet à
 * l'ouverture, puis {@link LotoDrawPayload} par numéro). Le marquage des
 * tickets est déduit localement de la liste des numéros tirés.</p>
 */
public class LotoScreen extends Screen {

    private static final Identifier TEX_PANEL = Identifier.of("harbor", "textures/gui/loto/loto.png");
    private static final Identifier TEX_BTN = Identifier.of("harbor", "textures/gui/loto/button.png");
    private static final Identifier TEX_SQ = Identifier.of("harbor", "textures/gui/loto/buttonsquare.png");
    // socle des boutons ACHETER/LANCER/REJOUER : plaque shadow.png (direction),
    // comme RaftScreen.drawPlate — le bouton PNG existant reste dessiné par-dessus.
    private static final Identifier TEX_SHADOW = Identifier.of("harbor", "textures/gui/harbor/shadow.png");
    private static final int SHADOW_W = 1194, SHADOW_H = 648;

    // dimensions réelles des PNG + zone intérieure gris-bleu mesurée dans loto.png
    private static final int IMG_W = 2278, IMG_H = 1532;
    private static final float ZONE_X = 368, ZONE_Y = 612, ZONE_W = 1590, ZONE_H = 576;
    // bande bleu clair SOUS l'afficheur (les boutons) et bas du cadre navy : les
    // papiers du joueur sont posés en dessous, sur la table.
    private static final float STRIP_Y = 1200, STRIP_H = 192, PANEL_BOT = 1416;
    private static final float BTN_RATIO = 180f / 513f;   // button.png

    // encres sur l'intérieur gris-bleu clair
    private static final int INK_NAVY = 0xFF0D2B52;       // texte principal (navy du cadre)
    private static final int INK_SOFT = 0xB30D2B52;       // texte secondaire
    private static final int PAPER = 0xFFF6F1E4;          // papier de ticket
    private static final int PAPER_LINE = 0x220D2B52;     // cases vides
    private static final int MARK = 0xFF1E5FA8;            // pastille cochée (bleu profond, assorti au panneau)
    private static final int FLASH = 0xFFF2B33D;          // case qui vient de sortir

    // ── état serveur ──────────────────────────────────────────────────
    private byte phase;                 // 0 lobby, 1 tirage, 2 terminé
    private int[][] tickets = new int[0][];
    private final List<Integer> drawn = new ArrayList<>();
    private final boolean[] drawnSet = new boolean[91];
    private byte tiers;
    private int totalWon, maxDraws = 60;
    private long balance;

    // ── animation ─────────────────────────────────────────────────────
    private long openedAt;
    private long lastDrawMs = -1;
    private int lastNumber;
    private final Map<Integer, Long> drawTimes = new HashMap<>();   // numéro → moment du tirage

    // zones cliquables recalculées à chaque frame : {x, y, w, h}
    private int[] buyRect, startRect, replayRect;

    public LotoScreen(LotoStatePayload data) {
        super(Text.literal("Loto"));
        apply(data);
    }

    /** état complet (ouverture, achat, lancement, rejouer). */
    public void update(LotoStatePayload data) {
        apply(data);
    }

    private void apply(LotoStatePayload data) {
        phase = data.phase();
        tickets = data.tickets();
        drawn.clear();
        java.util.Arrays.fill(drawnSet, false);
        // BORNES : les numéros arrivent du fil en octets 0..255 — hors 1..90
        // (désync de version, octet corrompu) on IGNORE au lieu de crasher
        // l'écran sur drawnSet[91+].
        for (int n : data.drawn()) if (n >= 1 && n <= 90) { drawn.add(n); drawnSet[n] = true; }
        tiers = data.tiers();
        totalWon = data.totalWon();
        maxDraws = data.maxDraws();
        balance = data.balance();
        if (drawn.isEmpty()) { drawTimes.clear(); lastDrawMs = -1; lastNumber = 0; }
        else lastNumber = drawn.get(drawn.size() - 1);
    }

    /** un numéro tombe (payload ~2 s) : file, marquage, pop + son. */
    public void onDraw(LotoDrawPayload p) {
        int n = p.number() & 0xFF;
        if (n < 1 || n > 90) return;   // même borne que apply() : jamais de crash réseau
        drawn.add(n);
        drawnSet[n] = true;
        lastNumber = n;
        lastDrawMs = Util.getMeasuringTimeMs();
        drawTimes.put(n, lastDrawMs);
        if (p.amount() > 0) { totalWon += p.amount(); balance += p.amount(); }
        // un palier supérieur implique les inférieurs payés (le serveur paie tout d'un coup)
        if (p.tier() >= 1) tiers |= (byte) ((1 << p.tier()) - 1);
        if (p.finished()) phase = 2;
        // pop sonore : pling, plus aigu quand un de MES numéros sort
        boolean mine = onMyTickets(n);
        sfx(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), mine ? 1.6f : 1.0f);
    }

    private boolean onMyTickets(int n) {
        for (int[] t : tickets) for (int v : t) if (v == n) return true;
        return false;
    }

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = Util.getMeasuringTimeMs();
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : layer sombre peint en tête de render() (fade-in ~150 ms)
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = Util.getMeasuringTimeMs();

        // ── layer sombre progressif au-dessus du jeu ──
        float fade = MathHelper.clamp((now - openedAt) / 150f, 0f, 1f);
        ctx.fill(0, 0, width, height, ((int) (fade * 0xB4) << 24));

        // ── panneau loto.png ancré en haut : le bas de l'écran reste libre pour
        // les papiers, posés « sur la table » sous le cadre. RÈGLE PARTAGÉE avec
        // RaftScreen (mêmes deux fractions) : les deux panneaux s'adaptent à
        // l'identique à toute résolution/échelle GUI — rien ne bouge séparément. ──
        float s = Math.min(0.84f * height / IMG_H, 0.90f * width / IMG_W);
        int dw = (int) (IMG_W * s), dh = (int) (IMG_H * s);
        int dx = (width - dw) / 2, dy = (int) (height * 0.02f);
        ctx.drawTexture(TEX_PANEL, dx, dy, dw, dh, 0, 0, IMG_W, IMG_H, IMG_W, IMG_H);

        // AFFICHEUR (la zone sombre) : rien d'autre que le numéro qui tombe
        int bx = dx + (int) (ZONE_X * s), by = dy + (int) (ZONE_Y * s);
        int bw = (int) (ZONE_W * s), bh = (int) (ZONE_H * s);
        // bande claire sous l'afficheur : les commandes
        int sy = dy + (int) (STRIP_Y * s), sh = (int) (STRIP_H * s);
        int panelBot = dy + (int) (PANEL_BOT * s);

        buyRect = startRect = replayRect = null;

        // solde, posé sur le bleu clair juste au-dessus de l'afficheur
        String bal = Gold.SYMBOL + " " + Gold.format(balance);
        ctx.drawText(textRenderer, HarborUi.bold(HarborUi.t(bal)),
                bx + bw - textRenderer.getWidth(bal), by - 12, INK_NAVY, false);
        if (tickets.length > 0) {
            ctx.drawText(textRenderer, HarborUi.t(tickets.length + "/4 papiers"),
                    bx, by - 12, INK_SOFT, false);
        }

        switch (phase) {
            case 0 -> renderBoardLobby(ctx, bx, by, bw, bh);
            case 1 -> renderBoardDrawing(ctx, bx, by, bw, bh, now);
            default -> renderBoardEnded(ctx, bx, by, bw, bh);
        }
        renderControls(ctx, bx, sy, bw, sh, mouseX, mouseY);
        renderTickets(ctx, dx, panelBot, dw, height - panelBot, now);
    }

    // ── AFFICHEUR · phase 0 : le barème, en attendant les boules ──────
    private void renderBoardLobby(DrawContext ctx, int bx, int by, int bw, int bh) {
        centered(ctx, HarborUi.big("TIRAGE À VENIR"), bx + bw / 2, by + 7, INK_NAVY, 1.7f);
        String[][] rows = {
                {"QUINE", "une ligne complète", "+400"},
                {"DOUBLE QUINE", "deux lignes", "+900"},
                {"CARTON PLEIN", "les 15 numéros", "+3000"},
        };
        int rowH = Math.max(11, (bh - 40) / 3);
        int ry = by + 30;
        for (String[] r : rows) {
            ctx.drawText(textRenderer, HarborUi.bold(HarborUi.t(r[0])), bx + 12, ry, INK_NAVY, false);
            ctx.drawText(textRenderer, HarborUi.t(r[1]), bx + (int) (bw * 0.38f), ry, INK_SOFT, false);
            Text g = HarborUi.bold(HarborUi.t(r[2] + " " + Gold.SYMBOL));
            ctx.drawText(textRenderer, g, bx + bw - 12 - textRenderer.getWidth(g), ry, MARK, false);
            ry += rowH;
        }
    }

    // ── AFFICHEUR · phase 1 : LE CHIFFRE, plein cadre ─────────────────
    private void renderBoardDrawing(DrawContext ctx, int bx, int by, int bw, int bh, long now) {
        centered(ctx, HarborUi.t("N° " + drawn.size() + " / " + maxDraws),
                bx + bw / 2, by + 5, INK_SOFT, 1f);
        if (drawn.isEmpty()) {
            centered(ctx, HarborUi.big("· · ·"), bx + bw / 2, by + bh / 2 - 8, INK_SOFT, 2.5f);
            return;
        }
        float t = lastDrawMs < 0 ? 1f : MathHelper.clamp((now - lastDrawMs) / 220f, 0f, 1f);
        float ease = 1 - (1 - t) * (1 - t);
        float sc = bh * 0.36f / textRenderer.fontHeight * (1f + 0.3f * (1 - ease));
        float shake = (1 - t) * 3f * MathHelper.sin((now - lastDrawMs) * 0.11f);
        boolean mine = onMyTickets(lastNumber);
        float ncx = bx + bw / 2f + shake, ncy = by + bh * 0.46f;
        // halo doré quand la boule est sur un de MES papiers
        if (mine) {
            float r = bh * 0.24f * (1f + 0.18f * (1 - ease));
            HarborShaders.rrect(ctx, ncx - r, ncy - r, r * 2, r * 2, r, 0x33F2B33D);
        }
        Text txt = HarborUi.big(String.valueOf(lastNumber));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(ncx, ncy, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, txt, -textRenderer.getWidth(txt) / 2, -textRenderer.fontHeight / 2,
                mine ? MARK : INK_NAVY, false);
        ctx.getMatrices().pop();
        renderQueue(ctx, bx, by, bw, bh);
    }

    // ── AFFICHEUR · phase 2 : le gain, en grand ───────────────────────
    private void renderBoardEnded(DrawContext ctx, int bx, int by, int bw, int bh) {
        boolean carton = (tiers & 4) != 0;
        centered(ctx, HarborUi.big(carton ? "CARTON PLEIN !" : totalWon > 0 ? "GAGNÉ !" : "TIRAGE TERMINÉ"),
                bx + bw / 2, by + 8, carton ? 0xFFC08A3E : INK_NAVY, 1.8f);
        if (totalWon <= 0) {
            centered(ctx, HarborUi.t("Pas de gain cette fois — la mer donnera demain."),
                    bx + bw / 2, by + bh / 2, INK_SOFT, 1f);
            return;
        }
        Text t = HarborUi.big("+" + Gold.format(totalWon) + " " + Gold.SYMBOL);
        float sc = bh * 0.30f / textRenderer.fontHeight;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(bx + bw / 2f, by + bh * 0.52f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, -textRenderer.fontHeight / 2,
                MARK, false);
        ctx.getMatrices().pop();
        List<String> parts = new ArrayList<>();
        if ((tiers & 1) != 0) parts.add("quine");
        if ((tiers & 2) != 0) parts.add("double quine");
        if (carton) parts.add("carton plein");
        centered(ctx, HarborUi.t(String.join(" · ", parts) + " — déjà crédité sur ton solde"),
                bx + bw / 2, by + bh - 16, INK_SOFT, 1f);
    }

    // ── file des derniers numéros : cases buttonsquare.png, bas d'afficheur
    private void renderQueue(DrawContext ctx, int bx, int by, int bw, int bh) {
        int shown = Math.min(9, drawn.size() - 1);   // sans le numéro en cours
        if (shown <= 0) return;
        int cell = MathHelper.clamp(bh / 7, 9, 20), gap = 3;
        int qx = bx + bw / 2 - (shown * (cell + gap) - gap) / 2;
        int qy = by + bh - cell - 5;
        for (int i = 0; i < shown; i++) {
            int n = drawn.get(drawn.size() - 2 - i);   // du plus récent au plus vieux
            int x = qx + i * (cell + gap);
            ctx.drawTexture(TEX_SQ, x, qy, cell, cell, 0, 0, 186, 180, 186, 180);
            centeredCell(ctx, String.valueOf(n), x + cell / 2f, qy + cell / 2f, INK_NAVY, cell);
        }
    }

    // ── COMMANDES : dans la bande claire, sous l'afficheur ────────────
    private void renderControls(DrawContext ctx, int sx, int sy, int sw, int sh, int mx, int my) {
        int bh = Math.max(13, sh - 6);
        int bw = Math.min((int) (bh / BTN_RATIO), (sw - 26) / 2);
        bh = (int) (bw * BTN_RATIO);
        int by = sy + (sh - bh) / 2;
        switch (phase) {
            case 0 -> {
                boolean canBuy = tickets.length < 4 && balance >= 250;
                String buy = tickets.length >= 4 ? "4 PAPIERS MAX"
                        : balance < 250 ? "SOLDE INSUFFISANT"
                        : "ACHETER UN PAPIER — 250 " + Gold.SYMBOL;
                buyRect = new int[]{sx + sw / 2 - bw - 6, by, bw, bh};
                drawButton(ctx, buyRect, buy, canBuy, mx, my);
                startRect = new int[]{sx + sw / 2 + 6, by, bw, bh};
                drawButton(ctx, startRect, "LANCER LE TIRAGE", tickets.length > 0, mx, my);
            }
            case 1 -> centered(ctx, HarborUi.t("Tes numéros se cochent tout seuls…"),
                    sx + sw / 2, sy + sh / 2 - 4, INK_SOFT, 1f);
            default -> {
                replayRect = new int[]{sx + sw / 2 - bw / 2, by, bw, bh};
                drawButton(ctx, replayRect, "REJOUER", true, mx, my);
            }
        }
    }

    // ── les papiers de loto : inclinés, ombrés, cochés automatiquement ─
    private void renderTickets(DrawContext ctx, int px, int top, int pw, int bandH, long now) {
        int n = tickets.length;
        if (n == 0) {
            if (phase == 0) centered(ctx, HarborUi.t("Aucun papier en main — achètes-en un pour jouer."),
                    px + pw / 2, top + Math.max(6, bandH / 2 - 4), 0xA0FFFFFF, 1f);
            return;
        }
        int gap = 10;
        int byWidth = (Math.min(pw, width - 16) - (n - 1) * gap - 8) / n;
        int cell = MathHelper.clamp(Math.min((byWidth - 8) / 5, (bandH - 20) / 3), 7, 22);
        int tw = cell * 5 + 8, th = cell * 3 + 8;
        int tx0 = px + pw / 2 - (n * tw + (n - 1) * gap) / 2;
        int ty = top + Math.max(4, (bandH - th) / 2);
        for (int i = 0; i < n; i++) {
            int tx = tx0 + i * (tw + gap);
            float angle = (i % 2 == 0 ? -1.6f : 1.4f) + (i == 3 ? 0.5f : 0);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(tx + tw / 2f, ty + th / 2f, 0);
            ctx.getMatrices().multiply(RotationAxis.POSITIVE_Z.rotationDegrees(angle));
            ctx.getMatrices().translate(-tw / 2f, -th / 2f, 0);
            // ombre douce puis papier
            HarborShaders.rrect(ctx, 2, 3, tw, th, 4, 0x33000000);
            HarborShaders.rrect(ctx, 0, 0, tw, th, 4, PAPER);
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 5; c++) {
                    int num = tickets[i][r * 5 + c];
                    int x = 4 + c * cell, y = 4 + r * cell;
                    // num vient du réseau (octet 0..255) : borne avant drawnSet[91]
                    boolean marked = num >= 1 && num <= 90 && drawnSet[num];
                    if (marked) {
                        // flash animé pendant ~700 ms quand le numéro vient de sortir
                        Long at = drawTimes.get(num);
                        float f = at == null ? 1f : MathHelper.clamp((now - at) / 700f, 0f, 1f);
                        int col = lerpColor(FLASH, MARK, f);
                        int inset = f < 1f ? 0 : 1;   // le flash gonfle légèrement la pastille
                        HarborShaders.rrect(ctx, x + inset, y + inset,
                                cell - 2 * inset - 1, cell - 2 * inset - 1, (cell - 1) / 2, col);
                        centeredCell(ctx, String.valueOf(num), x + cell / 2, y + cell / 2, 0xFFF6F1E4, cell);
                    } else {
                        HarborShaders.rrect(ctx, x + 1, y + 1, cell - 3, cell - 3, 2, PAPER_LINE);
                        centeredCell(ctx, String.valueOf(num), x + cell / 2, y + cell / 2, INK_NAVY, cell);
                    }
                }
            }
            ctx.getMatrices().pop();
        }
    }

    /** numéro centré dans une case de ticket, réduit si la case est petite. */
    private void centeredCell(DrawContext ctx, String s, float x, float y, int color, int cell) {
        float sc = Math.min(0.85f, (cell - 4) / (float) Math.max(10, textRenderer.getWidth(s)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, HarborUi.bold(HarborUi.t(s)),
                -textRenderer.getWidth(s) / 2, -textRenderer.fontHeight / 2, color, false);
        ctx.getMatrices().pop();
    }

    // ── bouton button.png à ratio natif + libellé, hover/grisé ────────
    private void drawButton(DrawContext ctx, int[] r, String label, boolean enabled,
                            int mx, int my) {
        boolean hov = enabled && HarborLayout.hit(mx, my, r[0], r[1], r[2], r[3]);
        int y = r[1] + (hov ? 1 : 0);   // enfoncé d'1 px au survol/clic
        // socle : plaque shadow.png discrète sous le bouton, légèrement plus large
        int padX = Math.max(4, r[2] / 20);
        ctx.drawTexture(TEX_SHADOW, r[0] - padX, y - 2, r[2] + padX * 2, r[3] + 8,
                0, 0, SHADOW_W, SHADOW_H, SHADOW_W, SHADOW_H);
        ctx.drawTexture(TEX_BTN, r[0], y, r[2], r[3], 0, 0, 513, 180, 513, 180);
        if (hov) HarborShaders.rrect(ctx, r[0] + 2, y + 2, r[2] - 4, r[3] - 4, r[3] / 3, 0x2EFFFFFF);
        if (!enabled) HarborShaders.rrect(ctx, r[0] + 1, y + 1, r[2] - 2, r[3] - 2, r[3] / 3, 0x66404A55);
        Text t = HarborUi.bold(HarborUi.t(label));
        float sc = Math.min(1f, (r[2] - 16) / (float) Math.max(1, textRenderer.getWidth(t)));
        ctx.getMatrices().push();
        ctx.getMatrices().translate(r[0] + r[2] / 2f, y + r[3] / 2f, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, -textRenderer.fontHeight / 2,
                enabled ? 0xFFF3F8FF : 0x99DCE6FF, false);
        ctx.getMatrices().pop();
    }

    /** texte centré horizontalement, échelle libre. */
    private void centered(DrawContext ctx, Text t, int x, int y, int color, float sc) {
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(sc, sc, 1f);
        ctx.drawText(textRenderer, t, -textRenderer.getWidth(t) / 2, 0, color, false);
        ctx.getMatrices().pop();
    }

    private static int lerpColor(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF, aa = (a >>> 24);
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF, ba = (b >>> 24);
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            if (hit(buyRect, mx, my) && tickets.length < 4 && balance >= 250) {
                ClientPlayNetworking.send(new LotoActionPayload(1));
                sfx(SoundEvents.UI_BUTTON_CLICK.value(), 1.1f);
                return true;
            }
            if (hit(startRect, mx, my) && tickets.length > 0) {
                ClientPlayNetworking.send(new LotoActionPayload(2));
                sfx(SoundEvents.UI_BUTTON_CLICK.value(), 0.9f);
                return true;
            }
            if (hit(replayRect, mx, my)) {
                ClientPlayNetworking.send(new LotoActionPayload(3));
                sfx(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private static boolean hit(int[] r, double mx, double my) {
        return r != null && mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3];
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
