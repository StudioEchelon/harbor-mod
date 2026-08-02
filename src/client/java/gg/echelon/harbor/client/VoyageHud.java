package gg.echelon.harbor.client;

import gg.echelon.harbor.game.SeaRegions;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/**
 * HUD DE CAP DES VOYAGES (Phase 2) — petit bandeau discret en bas à gauche :
 * ZONE COURANTE + (si un contrat est en cours) CAP et DISTANCE vers la zone
 * cible du premier contrat actif. Alimenté par
 * {@link gg.echelon.harbor.network.VoyagesDataPayload} (le receiver appelle
 * {@link #setTargetRegion}). Échantillonnage {@link RegionScan} throttlé (750 ms),
 * jamais par frame.
 */
public final class VoyageHud {

    /** région cible du contrat suivi (-1 = aucun contrat actif). */
    private static volatile int targetRegion = -1;

    private static long lastSampleMs = 0;
    private static int sampledFor = Integer.MIN_VALUE;
    private static double[] cached;   // {dx,dz,dist} vers targetRegion

    private VoyageHud() {}

    public static void init() {
        ClientPerf.hud("voyage-hud", (ctx, tick) -> render(ctx));
    }

    /** appelé à chaque VoyagesDataPayload : la 1re région de contrat actif suivie. */
    public static void setTargetRegion(int region) { targetRegion = region; }

    private static void render(DrawContext ctx) {
        if (!HudOptions.voyage.visible) return;
        int target = targetRegion;
        if (target < 0) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null || mc.options.hudHidden || mc.currentScreen != null) return;

        // ── échelle réglable, ancrée en bas-gauche (coin du panneau) ──
        int sh0 = ctx.getScaledWindowHeight();
        float scale = HudOptions.voyage.scale;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, sh0, 0);
        ctx.getMatrices().scale(scale, scale, 1f);
        ctx.getMatrices().translate(0, -sh0, 0);

        double px = mc.player.getX(), pz = mc.player.getZ();
        int cur = SeaRegions.regionId(px, pz);

        // échantillonnage throttlé du cap vers la zone cible
        long now = System.currentTimeMillis();
        if (sampledFor != target || now - lastSampleMs > 750) {
            cached = cur == target ? null : RegionScan.nearest(target, px, pz);
            sampledFor = target;
            lastSampleMs = now;
        }

        var tr = mc.textRenderer;
        Text zone = Text.translatable(SeaRegions.nameKey(cur)).setStyle(HarborUi.FONT);
        String cap;
        if (cur == target) cap = HarborUi.tr("harbor.hud.voyage.arrived");
        else if (cached != null) cap = RegionScan.dir(cached[0], cached[1]) + " " + (int) cached[2] + "m → "
                + Text.translatable(SeaRegions.nameKey(target)).getString();
        else cap = "…";

        int w = Math.max(tr.getWidth(zone), tr.getWidth(HarborUi.t(cap))) + 24;
        int h = 30;
        int x = 8, y = ctx.getScaledWindowHeight() - h - 8;

        // style HUD unifié : panneau noir translucide arrondi, aucun ornement
        HarborShaders.rrect(ctx, x, y, w, h, 6, 0x99000000 | HudOptions.voyage.rgb(0x000000));
        ctx.drawText(tr, Text.literal("⚓ ").setStyle(HarborUi.FONT).append(zone), x + 12, y + 5, 0xFFFFFFFF, false);
        ctx.drawText(tr, HarborUi.t(cap), x + 12, y + 17, 0xFFB9C6CE, false);

        ctx.getMatrices().pop();
    }
}
