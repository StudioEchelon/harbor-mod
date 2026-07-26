package gg.echelon.harbor.client;

import gg.echelon.harbor.network.HomeGoPayload;
import gg.echelon.harbor.network.HomesDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /homes — liste d'ancrages : chaque domicile est une ligne (ancre, nom, coords,
 * bouton RENTRER), compteur « utilisés/limite » en badge selon le rang. L'ajout
 * est grisé quand la limite est atteinte (→ /sethome). Accent crème/encre papier.
 * Le serveur re-résout la destination.
 */
public class HomesScreen extends Screen {

    private static final int W = 400, H = 250;

    // couleurs propres au thème « carnet » de cet écran (papier crème encré)
    private static final int PAPER_DESC = 0xCCFBE6C8;   // sous-titre
    private static final int PAPER_DIM = 0x99E8D9B8;    // coordonnées
    private static final int PAPER_OFF = 0x66E8D9B8;    // ligne d'ajout désactivée

    private final HomesDataPayload data;
    private long openedAt;
    private boolean captured;
    private int hovered = -1;

    public HomesScreen(HomesDataPayload data) {
        super(Text.translatable("harbor.ui.homes.title"));
        this.data = data;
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
                new String[]{tr("harbor.ui.homes.tab")}, 0, mouseX, mouseY, GOLD, ORANGE);
        int bodyY = HarborUi.bodyY(y);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;

        List<HomesDataPayload.Entry> homes = data.homes();
        int used = homes.size(), limit = data.limit();

        // compteur utilisés/limite, pilule (dessinée avant le titre pour connaître sa largeur)
        int badgeW = HarborLayout.badge(ctx, textRenderer, tr("harbor.ui.homes.count", used, limit),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);

        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.homes.headline"), W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP, CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.homes.desc")),
                x + HarborLayout.PAD, descY, PAPER_DESC, false);

        hovered = -1;
        final int rowH = HarborLayout.ROW_H - 4;      // hauteur visible d'une ligne
        final int rw = W - HarborLayout.PAD * 2;
        for (int i = 0; i < homes.size(); i++) {
            HomesDataPayload.Entry e = homes.get(i);
            float ease = MathHelper.clamp((now - openedAt - 40L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = x + HarborLayout.PAD - (int) ((1 - ease) * 26);
            int ry = top + i * HarborLayout.ROW_H;

            int bw = 88, bh = 18, bxx = rx + rw - bw - HarborLayout.GAP, byy = ry + (rowH - bh) / 2;
            boolean bhov = HarborLayout.hit(mouseX, mouseY, bxx, byy, bw, bh);

            // entrée de carnet
            HarborLayout.rowBg(ctx, rx, ry, rw, rowH, false,
                    HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rowH));
            // trombone/ancre
            ctx.drawText(textRenderer, t("⚓"), rx + HarborLayout.GAP + 2, ry + 7,
                    HarborLayout.GOLD, false);
            int nameX = rx + 26;
            int nameW = bxx - HarborLayout.GAP - nameX;
            ctx.drawText(textRenderer, t(clip(e.name(), nameW)), nameX, ry + 3, CREAM, false);
            ctx.drawText(textRenderer, t(clip(e.x() + ", " + e.y() + ", " + e.z(), nameW)),
                    nameX, ry + 13, PAPER_DIM, false);

            HarborLayout.button(ctx, textRenderer, bxx, byy, bw, bh,
                    tr("harbor.ui.homes.go"), bhov, true, HarborLayout.GOLD);
            if (bhov) hovered = i;
        }

        // ligne d'ajout informative (désactivée si limite atteinte → /sethome)
        int addY = top + homes.size() * HarborLayout.ROW_H;
        boolean full = used >= limit;
        HarborShaders.rrect(ctx, x + HarborLayout.PAD, addY, rw, rowH, 9, HarborLayout.SLOT_BG);
        HarborShaders.embossInset(ctx, x + HarborLayout.PAD, addY, rw, rowH, 9);
        String addText = full ? tr("harbor.ui.homes.full") : tr("harbor.ui.homes.add");
        HarborLayout.left(ctx, textRenderer, clip(addText, rw - HarborLayout.PAD),
                x + HarborLayout.PAD + 10, addY, rowH, full ? PAPER_OFF : HarborLayout.GOLD);

        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hovered >= 0 && hovered < data.homes().size()) {
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            ClientPlayNetworking.send(new HomeGoPayload(data.homes().get(hovered).name()));
            if (client != null) client.setScreen(null);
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
