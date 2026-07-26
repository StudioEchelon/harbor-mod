package gg.echelon.harbor.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.client.fx.SeaSky;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * HORIZON/fog cyan en Haute Mer : léger voile cyan à l'horizon pour la
 * profondeur. On repasse APRÈS render() (qui a fixé la couleur de fog via
 * RenderSystem) et on reteinte la couleur du shader en gardant sa clarté.
 *
 * On NE TOUCHE PAS quand la caméra est immergée (eau/lave) : le fog sous-marin
 * vanilla reste intact — cohérent avec MistFogMixin.
 */
@Mixin(BackgroundRenderer.class)
public abstract class SeaFogColorMixin {

    @Inject(method = "render", at = @At("TAIL"))
    private static void harbor$seaHorizon(Camera camera, float tickDelta, ClientWorld world,
                                          int viewDistance, float skyDarkness, CallbackInfo ci) {
        if (!SeaSky.isSeaWorld(world)) return;
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;
        float[] f = RenderSystem.getShaderFogColor();
        float[] c = SeaSky.tintFog(f[0], f[1], f[2]);
        RenderSystem.setShaderFogColor(c[0], c[1], c[2], f[3]);
    }
}
