package gg.echelon.harbor.client;

import gg.echelon.harbor.network.WalletPayload;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

import static gg.echelon.harbor.client.HarborUi.t;

/**
 * PORTEFEUILLE — plein écran, même DA codée que l'arbre de quêtes.
 *
 * <p>Deux cartes, une par monnaie : le solde en gros, le rang au classement,
 * et ce à quoi la monnaie sert. L'ancien {@code /money} recrachait deux lignes
 * de chat qui défilaient aussitôt.</p>
 *
 * <p>Aucune valeur n'est calculée ici : tout vient du serveur
 * ({@link WalletPayload}). Un solde affiché doit être le solde réel.</p>
 */
public class WalletScreen extends Screen {

    private static final int VEIL     = 0xF0081512;
    private static final int CARD     = 0xFF14302A;
    private static final int EDGE     = 0xFF3E7A68;
    private static final int INK      = 0xFFCFF5E4;
    private static final int INK_SOFT = 0xB3CFF5E4;
    private static final int GOLD     = 0xFFF2B33D;
    private static final int GEM      = 0xFFC292FF;

    private WalletPayload data;
    private final List<int[]> actionZones = new ArrayList<>();   // x,y,x2,y2,index
    private int[] closeZone;

    public WalletScreen(WalletPayload data) {
        super(Text.translatable("harbor.ui.wallet.title"));
        this.data = data;
    }

    public void update(WalletPayload p) { this.data = p; }

    @Override public boolean shouldPause() { return false; }
    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) { }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, VEIL);
        actionZones.clear();
        closeZone = null;

        int pad = Math.max(16, width / 40);
        ctx.drawText(textRenderer, HarborUi.big("PORTEFEUILLE"), pad, pad, INK, false);
        ctx.drawText(textRenderer, t("Tes deux monnaies, et où elles se dépensent."),
                pad, pad + 14, INK_SOFT, false);

        int cx = width - pad - 18, cyy = pad - 2, bh = 16;
        boolean chov = in(mouseX, mouseY, cx, cyy, 18, bh);
        HarborShaders.rrect(ctx, cx, cyy, 18, bh, bh / 2f, chov ? 0xFF6B2B24 : CARD);
        closeZone = new int[]{cx, cyy, cx + 18, cyy + bh, 0};
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t("✕"), cx, cyy, 18, bh, INK);

        int top = pad + 44, bot = height - pad;
        int cardH = Math.min(150, (bot - top - 16) / 2);
        int cardW = Math.min(520, width - pad * 2);
        int x = pad;

        card(ctx, mouseX, mouseY, x, top, cardW, cardH, "⛃", "OR", GOLD,
                data == null ? 0 : data.gold(),
                data == null ? 0 : data.goldRank(),
                "La monnaie de jeu : recherches du labo, kits, boutique.",
                "Voir le classement", 0);

        card(ctx, mouseX, mouseY, x, top + cardH + 16, cardW, cardH, "❖", "COINZ", GEM,
                data == null ? 0 : data.coinz(),
                data == null ? 0 : data.coinzRank(),
                "La monnaie premium : cosmétiques, recherches accélérées.",
                "Voir la boutique", 1);

        super.render(ctx, mouseX, mouseY, delta);
    }

    private void card(DrawContext ctx, int mouseX, int mouseY, int x, int y, int w, int h,
                      String sym, String name, int color, long amount, int rank,
                      String usage, String action, int idx) {
        HarborLayout.panel(ctx, x, y, w, h);
        ctx.draw();

        int tx = x + 20, ty = y + 16;
        ctx.drawText(textRenderer, HarborUi.bold(t(sym + "  " + name)), tx, ty, color, false);

        // le solde, en grand : c'est l'information que le joueur vient chercher
        ctx.getMatrices().push();
        ctx.getMatrices().translate(tx, ty + 18, 0);
        ctx.getMatrices().scale(2.6f, 2.6f, 1f);
        ctx.drawText(textRenderer, HarborUi.bold(t(group(amount))), 0, 0, color, false);
        ctx.getMatrices().pop();

        int ry = ty + 18 + (int) (2.6f * 9) + 8;
        ctx.drawText(textRenderer,
                t(rank > 0 ? "Classement : " + rank + (rank == 1 ? "er" : "e") : "Non classé"),
                tx, ry, rank > 0 ? INK : INK_SOFT, false);
        ctx.drawText(textRenderer, t(usage), tx, ry + 13, INK_SOFT, false);

        int bw = textRenderer.getWidth(t(action)) + 26, bh2 = 18;
        int bx = x + w - bw - 20, by = y + h - bh2 - 16;
        boolean hov = in(mouseX, mouseY, bx, by, bw, bh2);
        HarborShaders.rrect(ctx, bx, by, bw, bh2, bh2 / 2f, hov ? 0xFF1E4038 : CARD);
        HarborShaders.outline(ctx, bx, by, bw, bh2, bh2 / 2f, 1.3f, EDGE);
        actionZones.add(new int[]{bx, by, bx + bw, by + bh2, idx});
        ctx.draw();
        HarborLayout.label(ctx, textRenderer, t(action), bx, by, bw, bh2, INK);
    }

    /** 1 234 567 — un solde à six chiffres est illisible sans séparateur. */
    private static String group(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) out.append(' ');
            out.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + out;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] z : actionZones) {
            if (mx >= z[0] && mx <= z[2] && my >= z[1] && my <= z[3]) {
                if (client != null && client.player != null && client.player.networkHandler != null) {
                    close();
                    client.player.networkHandler.sendChatCommand(z[4] == 0 ? "baltop" : "shop");
                }
                return true;
            }
        }
        if (closeZone != null && mx >= closeZone[0] && mx <= closeZone[2]
                && my >= closeZone[1] && my <= closeZone[3]) {
            close();
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }
}
