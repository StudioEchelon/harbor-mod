package gg.echelon.harbor.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.net.URI;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /vote — petit dossier DA Harbor : les sites de vote (URLs placeholder
 * configurables ci-dessous), clic → ouvre le navigateur. Compteur perso
 * envoyé par le serveur, +1 clé de vote par vote validé.
 */
public class VoteScreen extends Screen {

    /** sites de vote (placeholders — à remplacer par les vraies pages). */
    private static final String[][] SITES = {
            {"serveur-prive.net", "https://serveur-prive.net/minecraft/harbor"},
            {"top-serveurs.net", "https://top-serveurs.net/minecraft/harbor"},
            {"liste-serveurs.fr", "https://liste-serveurs-minecraft.org/harbor"},
    };

    private static final int W = 380, H = 236;

    private final int votes;
    private long openedAt;
    private boolean captured;
    private int hovered = -1;

    public VoteScreen(int votes) {
        super(Text.translatable("harbor.ui.vote.title"));
        this.votes = votes;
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

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        // NO-OP : fond peint en tête de render()
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        FrostedBackground.draw(ctx, width, height);
        long now = Util.getMeasuringTimeMs();
        float open = MathHelper.clamp((now - openedAt) / 260f, 0f, 1f);
        open = 1 - (1 - open) * (1 - open);
        int x = width / 2 - W / 2, y = height / 2 - H / 2 + (int) ((1 - open) * 26);

        HarborUi.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.vote.tab")}, 0, mouseX, mouseY, CYAN, CYAN_DARK);
        int bodyY = HarborUi.bodyY(y);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;

        // compteur perso, pilule dorée (largeur mesurée → clamp du titre)
        int badgeW = HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.vote.count", votes),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);

        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.vote.headline"),
                W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP, CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.vote.desc")),
                x + HarborLayout.PAD, descY, HarborLayout.PALE, false);

        // les sites : une rangée = nom + bouton VOTER
        hovered = -1;
        final int rowH = HarborLayout.ROW_H + 4;
        final int rw = W - HarborLayout.PAD * 2;
        for (int i = 0; i < SITES.length; i++) {
            float ease = MathHelper.clamp((now - openedAt - 45L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = x + HarborLayout.PAD - (int) ((1 - ease) * 26);
            int ry = top + i * (rowH + HarborLayout.GAP);
            HarborShaders.shadow(ctx, rx + 1, ry + 2, rw, rowH, HarborLayout.RADIUS, 6f, 0x4A17242A);
            HarborShaders.rrect(ctx, rx, ry, rw, rowH, HarborLayout.RADIUS, HarborLayout.PANEL_BG);
            HarborShaders.embossTop(ctx, rx, ry, rw, rowH, HarborLayout.RADIUS);

            int vbx = rx + rw - 76 - HarborLayout.GAP, vby = ry + (rowH - 20) / 2;
            boolean vhov = HarborLayout.hit(mouseX, mouseY, vbx, vby, 76, 20);

            int nameW = vbx - HarborLayout.GAP - (rx + 12);
            ctx.drawText(textRenderer, t(clip("🌐 " + SITES[i][0], nameW)),
                    rx + 12, ry + 8, CREAM, false);
            ctx.drawText(textRenderer, t(clip(tr("harbor.ui.vote.site", i + 1), nameW)),
                    rx + 12, ry + 20, HarborLayout.SUBTLE, false);
            HarborLayout.button(ctx, textRenderer, vbx, vby, 76, 20,
                    tr("harbor.ui.vote.button"), vhov, true, TEAL);
            if (vhov) hovered = i;
        }
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hovered >= 0) {
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            Util.getOperatingSystem().open(URI.create(SITES[hovered][1]));
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** tronque un libellé variable à {@code maxW} px avec « … » (fonte smooth). */
    private String clip(String s, int maxW) {
        if (maxW <= 0 || textRenderer.getWidth(t(s)) <= maxW) return s;
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() > 1 && textRenderer.getWidth(t(sb + "…")) > maxW)
            sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
