package gg.echelon.harbor.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.client.AccessoriesClientState;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.FogShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * LUNETTES DE PLONGÉE — vision RÉELLEMENT claire sous l'eau. Même point
 * d'injection que {@code DivingLampFogMixin} (TAIL d'{@code applyFog}) et même
 * garde stricte : on ne touche à rien tant que la caméra n'est pas IMMERGÉE
 * dans l'eau, donc zéro effet de bord à sec, dans la lave ou dans la neige
 * poudreuse.
 *
 * <p>Les deux mixins ne peuvent pas se contredire : chacun ne fait que
 * REPOUSSER la distance de fog, et seulement si sa propre valeur est plus
 * lointaine que celle déjà posée. Le plus généreux gagne, quel que soit l'ordre
 * d'application.</p>
 */
@Mixin(BackgroundRenderer.class)
public abstract class GogglesFogMixin {

    /** portée de vision sous l'eau avec les lunettes (blocs) — verre optique. */
    private static final float GOGGLES_END = 128f;

    @Inject(method = "applyFog", at = @At("TAIL"), require = 0)
    private static void harbor$gogglesClear(Camera camera, BackgroundRenderer.FogType fogType,
                                            float viewDistance, boolean thickFog, float tickDelta,
                                            CallbackInfo ci) {
        if (camera.getSubmersionType() != CameraSubmersionType.WATER) return;
        if (!AccessoriesClientState.goggles()) return;

        if (GOGGLES_END > RenderSystem.getShaderFogEnd()) {
            RenderSystem.setShaderFogStart(fogType == BackgroundRenderer.FogType.FOG_SKY ? 0f : GOGGLES_END * 0.02f);
            RenderSystem.setShaderFogEnd(GOGGLES_END);
            RenderSystem.setShaderFogShape(FogShape.SPHERE);
        }

        // couleur : on tire franchement vers un cyan clair — sans ça, la portée
        // repoussée ne se VOIT pas (tout reste noyé dans le bleu sombre).
        float[] col = RenderSystem.getShaderFogColor();
        RenderSystem.setShaderFogColor(
                Math.max(col[0], 0.36f), Math.max(col[1], 0.62f), Math.max(col[2], 0.78f), col[3]);
    }
}
