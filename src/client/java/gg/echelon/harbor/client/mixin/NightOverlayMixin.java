package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.NightFx;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * NUITS VARIABLES : le voile + la vignette sont dessinés AVANT le HUD, pour
 * que la hotbar, les cœurs et le chat restent parfaitement lisibles même en
 * pleine nuit d'encre. Quelques quads plats, aucune allocation.
 */
@Mixin(InGameHud.class)
public abstract class NightOverlayMixin {

    @Inject(method = "render", at = @At("HEAD"))
    private void harbor$nightVeil(DrawContext ctx, RenderTickCounter counter, CallbackInfo ci) {
        NightFx.renderOverlay(ctx);
    }
}
