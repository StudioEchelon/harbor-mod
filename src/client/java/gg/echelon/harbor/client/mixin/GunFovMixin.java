package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.GunFeel;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Zoom ADS : le FOV du rendu monde descend à ~70 % en visée (armes à feu). */
@Mixin(GameRenderer.class)
public abstract class GunFovMixin {

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void harbor$adsZoom(Camera camera, float tickDelta, boolean changingFov,
                                CallbackInfoReturnable<Double> cir) {
        if (!changingFov) return;   // ne zoome que le monde, pas le rendu de la main
        float m = GunFeel.fovMultiplier();
        if (m < 0.999f) cir.setReturnValue(cir.getReturnValue() * m);
    }
}
