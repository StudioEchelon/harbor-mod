package gg.echelon.harbor.client;

import gg.echelon.harbor.game.CoinZ;
import gg.echelon.harbor.network.BourseActionPayload;
import gg.echelon.harbor.network.BourseDataPayload;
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
 * BOURSE (Phase 5) — dossier bleu royal plein écran (DA Harbor, patron
 * {@link VoyagesScreen}). Quatre opérations en cartes : acheter/vendre des
 * émeraudes et acheter/convertir des Points de Recherche, avec taux affichés et
 * PLAFONDS QUOTIDIENS restants. Autorité serveur : caps + fonds re-vérifiés.
 */
public class BourseScreen extends Screen {

    private static final int W = 512, H = 288;

    // ── tokens de rendu (charte Harbor) ────────────────────────────────────
    private static final int TXT = HarborLayout.CREAM;
    private static final int TXT2 = HarborLayout.PALE;
    private static final int TXT3 = HarborLayout.SUBTLE;
    /** accent spécifique « vendre des émeraudes » (bleu marchand). */
    private static final int BLUE = 0xFF3D9BE8;
    /** teinte de la pastille PR (lilas assombri). */
    private static final int PR_BG = 0x4D3B2E66;

    private BourseDataPayload data;
    private long openedAt;
    private boolean captured;

    /** boutons {x,y,w,h, op, n}. */
    private final List<int[]> buttons = new ArrayList<>();

    public BourseScreen(BourseDataPayload data) {
        super(Text.translatable("harbor.ui.bourse.title"));
        this.data = data;
    }

    public void update(BourseDataPayload d) { this.data = d; }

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

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.bourse.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.bourse.headline"), contentW - 220, CREAM);

        // soldes CoinZ + PR (pastilles haut-droite, chaînées)
        int rightX = x + W - pad;
        int used = HarborLayout.badge(ctx, textRenderer, "⛃ " + CoinZ.format(data.balance()),
                rightX, bodyY + 10, 17, HarborLayout.GOLD);
        String pr = "✦ " + data.pr() + " PR";
        int pw = textRenderer.getWidth(t(pr)) + 20;
        HarborShaders.rrect(ctx, rightX - used - HarborLayout.GAP - pw, bodyY + 10, pw, 17, 8.5f, PR_BG);
        HarborLayout.label(ctx, textRenderer, t(pr), rightX - used - HarborLayout.GAP - pw,
                bodyY + 10, pw, 17, LILAC);

        buttons.clear();
        int ax = x + pad, aw = contentW;
        int top = HarborLayout.contentY(bodyY);
        int bottom = y + H - 14;
        int pitch = (bottom - top + HarborLayout.GAP) / 4;
        int cardH = pitch - HarborLayout.GAP;

        // 1. acheter des émeraudes
        card(ctx, ax, top, aw, cardH, mouseX, mouseY, TEAL,
                "❇ " + tr("harbor.ui.bourse.embuy"),
                tr("harbor.ui.bourse.rate_buy", data.emBuyCost()),
                tr("harbor.ui.bourse.left", data.emBuyLeft()),
                new int[]{8, 32}, (byte) 1, data.emBuyLeft());
        // 2. vendre les émeraudes en main
        card(ctx, ax, top + pitch, aw, cardH, mouseX, mouseY, BLUE,
                "❇ " + tr("harbor.ui.bourse.emsell", data.emeralds()),
                tr("harbor.ui.bourse.rate_sell", data.emSellGain()),
                "", null, (byte) 2, data.emeralds());
        // 3. acheter des PR
        card(ctx, ax, top + 2 * pitch, aw, cardH, mouseX, mouseY, LILAC,
                "✦ " + tr("harbor.ui.bourse.prbuy"),
                tr("harbor.ui.bourse.rate_buy", data.prBuyCost()),
                tr("harbor.ui.bourse.left", data.prBuyLeft()),
                new int[]{10, 40}, (byte) 3, data.prBuyLeft());
        // 4. convertir des PR en CoinZ
        card(ctx, ax, top + 3 * pitch, aw, cardH, mouseX, mouseY, HarborLayout.GOLD,
                "✦ " + tr("harbor.ui.bourse.prsell"),
                tr("harbor.ui.bourse.rate_sell", data.prSellGain()),
                tr("harbor.ui.bourse.left", data.prSellLeft()),
                new int[]{10, 40}, (byte) 4, data.prSellLeft());

        super.render(ctx, mouseX, mouseY, delta);
    }

    /** une carte-opération : titre + taux + plafond + boutons de quantité.
     *  {@code quantities}=null → bouton unique « tout vendre » (op 2). */
    private void card(DrawContext ctx, int x, int y, int w, int h, int mouseX, int mouseY,
                      int accent, String title, String rate, String left,
                      int[] quantities, byte op, int available) {
        boolean hoverCard = HarborLayout.hit(mouseX, mouseY, x, y, w, h);
        HarborShaders.shadow(ctx, x + 1, y + 3, w - 2, h - 2, 9, 6f, 0x3317242A);
        HarborLayout.rowBg(ctx, x, y, w, h, false, hoverCard);
        HarborShaders.rrect(ctx, x + 7, y + 6, 3, h - 12, 2, accent);

        // ── boutons de quantité (ou bouton « tout vendre ») ────────────────
        int bh = 20, by = y + (h - bh) / 2;
        boolean can = available > 0;
        int blockX;
        if (quantities == null) {
            int bw = 96;
            blockX = x + w - bw - 12;
            boolean hover = HarborLayout.hit(mouseX, mouseY, blockX, by, bw, bh);
            HarborLayout.button(ctx, textRenderer, blockX, by, bw, bh,
                    tr("harbor.ui.bourse.sell_all"), hover, can, accent);
            if (can) buttons.add(new int[]{blockX, by, bw, bh, op, 0});
        } else {
            int bw = 46, gap = HarborLayout.GAP / 2;
            blockX = x + w - 12 - (bw * quantities.length + gap * (quantities.length - 1));
            int bx = blockX;
            for (int q : quantities) {
                // actif tant qu'il reste du quota (le serveur clampe à ce qui reste)
                boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, bh);
                HarborLayout.button(ctx, textRenderer, bx, by, bw, bh, "+" + q, hover, can, accent);
                if (can) buttons.add(new int[]{bx, by, bw, bh, op, q});
                bx += bw + gap;
            }
        }

        // ── textes (tronqués avant le bloc de boutons) ─────────────────────
        int tx = x + 16, textW = blockX - HarborLayout.GAP - tx;
        ctx.drawText(textRenderer, t(clip(title, textW)), tx, y + 7, TXT, false);
        ctx.drawText(textRenderer, t(clip(rate, textW)), tx, y + h - 16, TXT2, false);
        if (!left.isEmpty())
            HarborLayout.right(ctx, textRenderer, left, blockX - HarborLayout.GAP, y + h - 17,
                    HarborLayout.TEXT_H, TXT3);
    }

    /** tronque à la largeur mesurée (anti-débordement des libellés variables). */
    private String clip(String s, int maxW) {
        if (maxW <= 0) return "";
        if (textRenderer.getWidth(t(s)) <= maxW) return s;
        while (s.length() > 1 && textRenderer.getWidth(t(s + "…")) > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] b : buttons) {
            if (HarborLayout.hit(mx, my, b[0], b[1], b[2], b[3])) {
                ClientPlayNetworking.send(new BourseActionPayload((byte) b[4], b[5]));
                sfx(gg.echelon.harbor.HarborSounds.UI_CLICK, 1.3f);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
