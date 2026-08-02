package gg.echelon.harbor.client;

import gg.echelon.harbor.game.SeaRegions;
import gg.echelon.harbor.network.VoyagesActionPayload;
import gg.echelon.harbor.network.VoyagesDataPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

import static gg.echelon.harbor.client.HarborUi.*;

/**
 * CARTE DE ZONE (Phase 2) — rose des vents à waypoints des régions marines
 * nommées ({@link SeaRegions}), échantillonnées côté client autour du joueur
 * (zéro sync, {@link RegionScan}). Les zones plus profondes sont GATÉES : elles
 * apparaissent grisées tant que leur carte n'est pas débloquée (contrats +
 * CoinZ). Le bouton du bas débloque la zone suivante de la chaîne de progression.
 *
 * <p>Cadre métal {@link MachineSkin} (pas d'asset {@code HarborAsset} dédié à
 * la carte des voyages — {@code compassUi/compass.png} est déjà pris par
 * {@link HubScreen}, l'écran boussole).</p>
 */
public class VoyageMapScreen extends Screen {

    private static final int W = 480, H = 360;
    private static final int UNLOCK_CONTRACTS = 3;   // miroir de Voyages.UNLOCK_CONTRACTS

    // ── tokens de rendu (encre métal MachineSkin) ───────────────────────────
    private static final int TXT = MachineSkin.CREAM;
    private static final int TXT2 = MachineSkin.CREAM_DIM;
    private static final int TXT3 = MachineSkin.CREAM_FAINT;
    /** teinte d'un waypoint de région VERROUILLÉE (ardoise éteinte). */
    private static final int LOCKED = 0xFF4A5568;
    /** largeur max d'une étiquette de waypoint (anti-débordement). */
    private static final int TAG_W = 96;

    private VoyagesDataPayload data;
    private final double[][] waypoints = new double[SeaRegions.COUNT][];   // {dx,dz,dist} par région
    private long openedAt;
    private boolean captured;
    private int[] unlockZone;

    public VoyageMapScreen(VoyagesDataPayload data) {
        super(Text.translatable("harbor.ui.map.title"));
        this.data = data;
    }

    public void update(VoyagesDataPayload d) { this.data = d; }

    @Override
    protected void init() {
        openedAt = Util.getMeasuringTimeMs();
        if (!captured) { FrostedBackground.capture(); captured = true; sfx(gg.echelon.harbor.HarborSounds.UI_FOLDER_OPEN, 1.0f); }
        var pl = MinecraftClient.getInstance().player;
        if (pl != null) {
            for (int r = 0; r < SeaRegions.COUNT; r++) waypoints[r] = RegionScan.nearest(r, pl.getX(), pl.getZ());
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
        int over = MachineSkin.wordOverhang(W);
        int x = width / 2 - W / 2;
        int y = Math.max(over + 2, height / 2 - H / 2 + over / 2) + (int) ((1 - open) * 26);

        MachineSkin.folder(ctx, textRenderer, x, y, W, H,
                new String[]{tr("harbor.ui.map.tab")}, 0, mouseX, mouseY);
        int bodyY = HarborUi.bodyY(y);

        int pad = HarborLayout.PAD;
        int contentW = W - 2 * pad;

        // badge « N/COUNT zones » — donnée réelle (masque de déblocage serveur)
        int unlockedCount = Integer.bitCount(data.unlocked() & ((1 << SeaRegions.COUNT) - 1));
        int zoneBadgeW = HarborLayout.badge(ctx, textRenderer,
                unlockedCount + "/" + SeaRegions.COUNT + " zones",
                x + W - pad, HarborLayout.titleY(bodyY), 18, HarborLayout.GOLD);
        HarborLayout.title(ctx, textRenderer, x + pad, HarborLayout.titleY(bodyY),
                tr("harbor.ui.map.headline"), contentW - zoneBadgeW - HarborLayout.GAP, MachineSkin.CREAM);

        var pl = MinecraftClient.getInstance().player;
        int curRegion = pl != null ? SeaRegions.regionId(pl.getX(), pl.getZ()) : 0;

        // ── rose des vents (conteneur carré CREUSÉ, centré) ────────────────
        int top = HarborLayout.contentY(bodyY);
        int footerY = y + H - 14 - HarborLayout.BTN_H;
        int side = Math.min(footerY - HarborLayout.GAP - top, contentW);
        int boxX = x + W / 2 - side / 2, boxY = top;
        int cxp = boxX + side / 2, cyp = boxY + side / 2;
        int maxR = side / 2 - 14;

        HarborShaders.rrect(ctx, boxX, boxY, side, side, 14, HarborLayout.PANEL_BG);
        HarborShaders.embossInset(ctx, boxX, boxY, side, side, 14);
        HarborShaders.outline(ctx, cxp - maxR, cyp - maxR, maxR * 2, maxR * 2, maxR, 1f, 0x33FFFFFF);
        HarborShaders.outline(ctx, cxp - maxR / 2, cyp - maxR / 2, maxR, maxR, maxR / 2f, 1f, 0x22FFFFFF);
        // cardinaux
        ctx.drawText(textRenderer, t("N"), cxp - 3, cyp - maxR - 10, TXT2, false);
        ctx.drawText(textRenderer, t("S"), cxp - 3, cyp + maxR + 2, TXT2, false);
        ctx.drawText(textRenderer, t("E"), cxp + maxR + 4, cyp - 4, TXT2, false);
        ctx.drawText(textRenderer, t("O"), cxp - maxR - 10, cyp - 4, TXT2, false);

        // waypoints
        for (int r = 0; r < SeaRegions.COUNT; r++) {
            double[] wp = waypoints[r];
            boolean unlocked = (data.unlocked() & (1 << r)) != 0;
            int col = (SeaRegions.COLORS[r] & 0xFFFFFF) | 0xFF000000;
            int nodeX, nodeY;
            if (wp == null) { nodeX = cxp; nodeY = cyp; }
            else {
                double dist = wp[2];
                double rr = MathHelper.clamp(dist / 2600.0, 0.16, 1.0) * maxR;
                double len = Math.max(1e-3, Math.hypot(wp[0], wp[1]));
                nodeX = cxp + (int) (wp[0] / len * rr);
                nodeY = cyp + (int) (wp[1] / len * rr);
            }
            int nc = unlocked ? col : LOCKED;
            HarborShaders.shadow(ctx, nodeX - 6, nodeY - 5, 13, 13, 5, 5f, 0x3317242A);
            HarborShaders.rrect(ctx, nodeX - 7, nodeY - 7, 14, 14, 5, nc);
            HarborShaders.embossTop(ctx, nodeX - 7, nodeY - 7, 14, 14, 5);
            if (r == curRegion) HarborShaders.outline(ctx, nodeX - 9, nodeY - 9, 18, 18, 6, 1.4f,
                    HarborLayout.GOLD);
            String tag = (unlocked ? "" : "🔒 ")
                    + clip(Text.translatable(SeaRegions.nameKey(r)).getString(), TAG_W);
            int tw = textRenderer.getWidth(t(tag));
            ctx.drawText(textRenderer, t(tag), nodeX - tw / 2, nodeY + 9, unlocked ? TXT : TXT3, false);
            if (wp != null) {
                String d = RegionScan.dir(wp[0], wp[1]) + " " + (int) wp[2] + "m";
                int dw = textRenderer.getWidth(t(d));
                ctx.drawText(textRenderer, t(d), nodeX - dw / 2, nodeY + 19, TXT2, false);
            }
        }
        // ancre au centre = le joueur
        HarborShaders.rrect(ctx, cxp - 5, cyp - 5, 10, 10, 3, MachineSkin.CREAM);
        ctx.drawText(textRenderer, t("⚓"), cxp - 3, cyp - 4, INK, false);

        // pied : déblocage de la zone suivante
        renderUnlock(ctx, x + pad, footerY, contentW, mouseX, mouseY);

        super.render(ctx, mouseX, mouseY, delta);

        // ── mot-symbole HARBOR : EN DERNIER (règle projet) ──
        MachineSkin.wordmark(ctx, x, y, W);
    }

    private void renderUnlock(DrawContext ctx, int bx, int by, int bw, int mouseX, int mouseY) {
        unlockZone = null;
        int h = HarborLayout.BTN_H;
        int next = -1, prev = SeaRegions.LAGON, rank = 0;
        for (int i = 0; i < SeaRegions.UNLOCK_CHAIN.length; i++) {
            int r = SeaRegions.UNLOCK_CHAIN[i];
            if ((data.unlocked() & (1 << r)) == 0) { next = r; prev = i > 0 ? SeaRegions.UNLOCK_CHAIN[i - 1] : r; rank = i; break; }
        }
        if (next < 0) {
            HarborLayout.label(ctx, textRenderer, tr("harbor.ui.map.all_unlocked"),
                    bx, by, bw, h, HarborLayout.GREEN);
            return;
        }
        int done = prev < data.completed().length ? data.completed()[prev] : 0;
        boolean ready = done >= UNLOCK_CONTRACTS;
        int cost = 200 + rank * 150;
        if (!ready) {
            // condition non remplie : simple rappel textuel, aucun bouton mort
            String hint = tr("harbor.ui.map.need", UNLOCK_CONTRACTS - done,
                    Text.translatable(SeaRegions.nameKey(prev)).getString(),
                    Text.translatable(SeaRegions.nameKey(next)).getString());
            HarborLayout.label(ctx, textRenderer, clip(hint, bw - 16), bx, by, bw, h,
                    HarborLayout.GOLD);
            return;
        }
        String label = tr("harbor.ui.map.unlock",
                Text.translatable(SeaRegions.nameKey(next)).getString(), cost);
        boolean hover = HarborLayout.hit(mouseX, mouseY, bx, by, bw, h);
        HarborLayout.button(ctx, textRenderer, bx, by, bw, h, label, hover, true, TEAL);
        unlockZone = new int[]{bx, by, bw, h};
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
        if (unlockZone != null && HarborLayout.hit(mx, my, unlockZone[0], unlockZone[1], unlockZone[2], unlockZone[3])) {
            ClientPlayNetworking.send(new VoyagesActionPayload((byte) 4, 0));
            sfx(gg.echelon.harbor.HarborSounds.UI_REWARD, 1.0f);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void sfx(net.minecraft.sound.SoundEvent e, float pitch) {
        if (client != null && client.player != null) client.player.playSound(e, 0.5f, pitch);
    }

    @Override public boolean shouldPause() { return false; }
}
