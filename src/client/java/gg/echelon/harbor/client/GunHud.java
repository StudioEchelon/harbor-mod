package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

/**
 * Réticule custom des armes à feu : point central + 4 traits fins arrondis
 * (SDF {@link HarborShaders#rrect}) qui s'écartent avec le mouvement/recul
 * et se resserrent en ADS. Remplace le crosshair vanilla (mixin InGameHud).
 */
public final class GunHud {

    private GunHud() {}

    /** compteur munitions près de la hotbar : chargeur / réserve inventaire. */
    public static void renderAmmo(DrawContext ctx) {
        var mc = MinecraftClient.getInstance();
        var gun = GunFeel.heldGun();
        if (gun == null || mc.player == null || mc.world == null) return;

        var stack = mc.player.getMainHandStack();
        var data = stack.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
        var n = data != null ? data.copyNbt() : new net.minecraft.nbt.NbtCompound();
        int mag = n.contains("ammo") ? n.getInt("ammo") : 0;

        int reserve = 0;
        var ammoItem = gun.ammo();
        if (ammoItem != null) {
            for (int i = 0; i < mc.player.getInventory().size(); i++) {
                var s = mc.player.getInventory().getStack(i);
                if (s.getItem() == ammoItem) reserve += s.getCount();
            }
        }

        int x = ctx.getScaledWindowWidth() / 2 + 95;
        int y = ctx.getScaledWindowHeight() - 21;
        boolean reloading = n.getLong("reload_until") > mc.world.getTime();
        String txt;
        int col;
        if (reloading) {
            long total = Math.max(1, n.getLong("reload_total"));
            long left = n.getLong("reload_until") - mc.world.getTime();
            int pct = (int) (100 - left * 100 / total);
            txt = "⟳ " + pct + "%";
            col = 0xFFFFC85A;
        } else {
            txt = mag + " §7/ " + reserve;
            col = mag == 0 ? 0xFFFF6A5A : 0xFFFFFFFF;
        }
        ctx.drawText(mc.textRenderer, net.minecraft.text.Text.literal(txt), x, y, col, true);
    }

    public static void renderCrosshair(DrawContext ctx) {
        var mc = MinecraftClient.getInstance();
        renderAmmo(ctx);
        if (mc.player == null || !mc.options.getPerspective().isFirstPerson()) return;
        GunFeel.frame();

        float cx = ctx.getScaledWindowWidth() / 2f;
        float cy = ctx.getScaledWindowHeight() / 2f;
        float gap = GunFeel.crosshairGap();
        float e = GunFeel.adsEased();

        // traits légèrement fondus en ADS (le point reste net)
        int aLine = (int) (230 - 100 * e);
        int rgb = ClientState.crosshairColor & 0xFFFFFF;
        int col = (aLine << 24) | rgb;
        int dot = 0xF2000000 | rgb;

        float th = 1.4f;    // épaisseur trait
        float len = 4.6f;   // longueur trait

        // ombre douce derrière le point (lisibilité sur fonds clairs)
        HarborShaders.rrect(ctx, cx - 2f, cy - 2f, 4f, 4f, 2f, 0x66000000, 2.2f, 0);
        // point central
        HarborShaders.rrect(ctx, cx - 1.1f, cy - 1.1f, 2.2f, 2.2f, 1.1f, dot);
        // 4 traits arrondis (haut / bas / gauche / droite)
        HarborShaders.rrect(ctx, cx - th / 2, cy - gap - len, th, len, th / 2, col);
        HarborShaders.rrect(ctx, cx - th / 2, cy + gap, th, len, th / 2, col);
        HarborShaders.rrect(ctx, cx - gap - len, cy - th / 2, len, th, th / 2, col);
        HarborShaders.rrect(ctx, cx + gap, cy - th / 2, len, th, th / 2, col);
    }
}
