package gg.echelon.harbor.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.client.WeatherFx;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.FogShape;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BRUME : quand l'événement météo est actif, la distance de fog est réduite
 * (fondu piloté par WeatherFx.mistStrength). On repasse APRÈS applyFog et on
 * resserre start/end — jamais l'inverse, pour ne pas casser cécité/eau/lave.
 */
@Mixin(BackgroundRenderer.class)
public abstract class MistFogMixin {

    private static final float MIST_END = 28f;   // visibilité en pleine brume

    @Inject(method = "applyFog", at = @At("TAIL"))
    private static void harbor$denseMist(Camera camera, BackgroundRenderer.FogType fogType,
                                         float viewDistance, boolean thickFog, float tickDelta,
                                         CallbackInfo ci) {
        // seulement la brume/nuit de surface : sous l'eau/lave, fog vanilla intact
        if (camera.getSubmersionType() != CameraSubmersionType.NONE) return;

        float mist = WeatherFx.mistStrength();
        float end = mist > 0.01f ? MathHelper.lerp(mist, viewDistance, MIST_END) : Float.MAX_VALUE;

        // NUITS VARIABLES : la nuit noire/d'encre resserre aussi l'horizon.
        // On combine par un MIN : brume + nuit d'encre restent cohérents
        // (jamais de cumul qui donnerait un noir total buggé).
        float night = gg.echelon.harbor.client.NightFx.fogEnd(viewDistance);
        if (night > 0f) end = Math.min(end, night);

        if (end == Float.MAX_VALUE) return;
        float start = fogType == BackgroundRenderer.FogType.FOG_SKY ? 0f : end * 0.15f;
        // on ne fait que RÉDUIRE : si un effet (cécité…) a déjà un fog plus
        // serré, on le laisse gagner
        if (end < RenderSystem.getShaderFogEnd()) {
            RenderSystem.setShaderFogStart(start);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogShape(FogShape.CYLINDER);
        }
    }
}
