package gg.echelon.harbor.client;

import gg.echelon.harbor.network.WarpGoPayload;
import gg.echelon.harbor.network.WarpsDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * /warps — liste de destinations : nom, coordonnées, bouton EMBARQUER. Spawn et
 * donjons épinglés en tête (bande d'accent + pastille « ÉPINGLÉ »). Accent
 * teal, sur cadre métal {@link MachineSkin} (pas d'asset {@code HarborAsset}
 * dédié aux warps/boussole : la boussole existe déjà côté {@link HubScreen}).
 * Le serveur re-résout la destination.
 */
public class WarpsScreen extends Screen {

    private static final int W = 400, H = 250;

    /** sous-titre / coordonnées : teinte teal pâle propre à cet écran. */
    private static final int TEAL_DESC = 0xCCB8E6E0, TEAL_DIM = 0x99B8E6E0;

    private final WarpsDataPayload data;
    private long openedAt;
    private boolean captured;
    private int hovered = -1;

    // défilement lissé de la liste (px)
    private float scroll, scrollTarget;
    private int contentH, viewH;

    public WarpsScreen(WarpsDataPayload data) {
        super(Text.translatable("harbor.ui.warps.title"));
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
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.warps.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);
        int descY = HarborLayout.contentY(bodyY) - HarborLayout.GAP;
        int top = descY + HarborLayout.TEXT_H + HarborLayout.GAP;

        int warpCount = data.warps().size();
        int badgeW = HarborLayout.badge(ctx, textRenderer,
                warpCount + (warpCount > 1 ? " destinations" : " destination"),
                x + W - HarborLayout.PAD, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + HarborLayout.PAD, HarborLayout.titleY(bodyY),
                tr("harbor.ui.warps.headline"), W - HarborLayout.PAD * 2 - badgeW - HarborLayout.GAP,
                MachineSkin.CREAM);
        ctx.drawText(textRenderer, t(tr("harbor.ui.warps.desc")),
                x + HarborLayout.PAD, descY, TEAL_DESC, false);

        List<WarpsDataPayload.Entry> warps = data.warps();
        hovered = -1;

        // ── liste défilable (plus de troncature silencieuse) ────────────────
        final int rowH = HarborLayout.ROW_H;                 // hauteur visible d'une ligne
        final int pitch = rowH + 4;
        final int rw = W - HarborLayout.PAD * 2 - 8;         // -8 : place pour la scrollbar
        int bottom = y + H - HarborLayout.PAD;
        viewH = bottom - top;
        contentH = warps.size() * pitch;

        int maxScroll = Math.max(0, contentH - viewH);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * 0.35f;
        if (Math.abs(scrollTarget - scroll) < 0.5f) scroll = scrollTarget;
        int off = (int) scroll;

        ctx.enableScissor(x + 4, top, x + W - 4, bottom);
        for (int i = 0; i < warps.size(); i++) {
            WarpsDataPayload.Entry e = warps.get(i);
            int ry = top + i * pitch - off;
            if (ry + rowH < top || ry > bottom) continue;     // hors vue : on saute le DESSIN
            float ease = MathHelper.clamp((now - openedAt - 40L * i) / 220f, 0f, 1f);
            ease = 1 - (1 - ease) * (1 - ease);
            int rx = x + HarborLayout.PAD - (int) ((1 - ease) * 26);

            int bw = 92, bh = 20, bxx = rx + rw - bw - HarborLayout.GAP;
            int byy = ry + (rowH - bh) / 2;
            boolean bhov = HarborLayout.hit(mouseX, mouseY, bxx, byy, bw, bh)
                    && mouseY >= top && mouseY <= bottom;

            HarborLayout.rowBg(ctx, rx, ry, rw, rowH, false,
                    HarborLayout.hit(mouseX, mouseY, rx, ry, rw, rowH)
                            && mouseY >= top && mouseY <= bottom);
            // bande d'accent pour spawn/donjons épinglés + pastille « ÉPINGLÉ »
            int pillW = 0;
            if (e.reserved()) {
                HarborShaders.rrect(ctx, rx, ry, 4, rowH, 2, HarborLayout.GOLD);
                pillW = HarborLayout.badge(ctx, textRenderer, "ÉPINGLÉ",
                        bxx - HarborLayout.GAP, ry + 3, 12, HarborLayout.GOLD) + HarborLayout.GAP;
            }

            int nameX = rx + 12;
            int nameW = bxx - HarborLayout.GAP - pillW - nameX;
            ctx.drawText(textRenderer, t(clip("⚓ " + e.name(), nameW)), nameX, ry + 5,
                    MachineSkin.CREAM, false);
            String coords = e.reserved() && e.x() == 0 && e.y() == 0 && e.z() == 0
                    ? e.desc()
                    : e.x() + ", " + e.y() + ", " + e.z();
            ctx.drawText(textRenderer, t(clip(coords, nameW)), nameX, ry + 16, TEAL_DIM, false);

            HarborLayout.button(ctx, textRenderer, bxx, byy, bw, bh,
                    tr("harbor.ui.warps.go"), bhov, true, TEAL);
            if (bhov) hovered = i;
        }
        ctx.disableScissor();

        HarborLayout.scrollbar(ctx, x + W - HarborLayout.PAD + 2, top, viewH, contentH, viewH, off);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (hovered >= 0 && hovered < data.warps().size()) {
            sfx(gg.echelon.harbor.HarborSounds.UI_TAB_SWITCH, 1.1f);
            ClientPlayNetworking.send(new WarpGoPayload(data.warps().get(hovered).name()));
            if (client != null) client.setScreen(null);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
        scrollTarget = MathHelper.clamp(scrollTarget - (float) vy * 24f, 0,
                Math.max(0, contentH - viewH));
        return true;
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
