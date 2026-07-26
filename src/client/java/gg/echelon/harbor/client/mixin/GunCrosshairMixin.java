package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.GunFeel;
import gg.echelon.harbor.client.GunHud;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Arme à feu en main : cache le crosshair vanilla, dessine le réticule custom
 *  (le reste du HUD n'est pas touché). */
@Mixin(InGameHud.class)
public class GunCrosshairMixin {

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void harbor$gunCrosshair(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        if (GunFeel.heldGun() == null) return;
        ci.cancel();
        GunHud.renderCrosshair(context);
    }
}
