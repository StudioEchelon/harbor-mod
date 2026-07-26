package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborClient;
import gg.echelon.harbor.client.HarborUi;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * INVENTAIRE HARBOR : panneau sombre du kit à la place de la texture vanilla,
 * cases redessinées, aperçu du joueur encadré, jauge de soif intégrée.
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin {

    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void harbor$bg(DrawContext ctx, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        InventoryScreen self = (InventoryScreen) (Object) this;
        int x = ((HandledScreenAccessor) self).harbor$x();
        int y = ((HandledScreenAccessor) self).harbor$y();
        long now = Util.getMeasuringTimeMs();

        HarborUi.panel(ctx, x - 4, y - 4, 184, 174);

        // cases cartoon creusées : toutes les positions viennent du handler
        for (Slot s : self.getScreenHandler().slots) {
            HarborUi.slot(ctx, x + s.x - 1, y + s.y - 1, 18);
        }

        // cadre de l'aperçu joueur + joueur qui suit la souris
        ctx.fill(x + 25, y + 7, x + 79, y + 79, 0x50061410);
        ctx.fill(x + 25, y + 7, x + 79, y + 8, 0x805AE68C);
        ctx.fill(x + 25, y + 78, x + 79, y + 79, 0x502E7B4C);
        var player = MinecraftClient.getInstance().player;
        if (player != null) {
            net.minecraft.client.gui.screen.ingame.InventoryScreen.drawEntity(ctx,
                    x + 26, y + 8, x + 78, y + 78, 28, 0.0625f, mouseX, mouseY, player);
        }

        // jauge de soif sous l'aperçu (10 gouttes compactes)
        for (int i = 0; i < 10; i++) {
            float lvl = HarborClient.clientThirst / 2f - i;
            int col = lvl >= 1 ? 0xFF3D9BE8 : lvl >= 0.5f ? 0x903D9BE8 : 0x30FFFFFF;
            int dx = x + 27 + i * 5;
            ctx.fill(dx, y + 82, dx + 3, y + 86, col);
        }

        // liseré animé (respiration) sur le bord du panneau
        float pulse = 0.5f + 0.5f * (float) Math.sin(now * 0.003);
        ctx.fill(x - 4, y - 4, x + 180, y - 3, ((int) (0x60 + 0x60 * pulse) << 24) | 0x5AE68C);
    }

    @Inject(method = "drawForeground", at = @At("HEAD"), cancellable = true)
    private void harbor$fg(DrawContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        ci.cancel();
        var tr = MinecraftClient.getInstance().textRenderer;
        ctx.drawText(tr, HarborUi.t("⚓ INVENTAIRE"), 97, 8, HarborUi.WHITE, false);
        ctx.drawText(tr, HarborUi.t("SAC"), 8, 74, HarborUi.DIM, false);
    }
}
