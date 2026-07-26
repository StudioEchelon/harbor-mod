package gg.echelon.harbor.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import gg.echelon.harbor.client.fx.DivingLampFx;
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
 * LAMPE DE PLONGÉE — dissipe la pénombre SOUS L'EAU. On repasse APRÈS applyFog
 * et, UNIQUEMENT quand la caméra est immergée dans l'eau et que la lampe (ou le
 * sous-marin) est active, on REPOUSSE la distance de fog et on éclaircit sa
 * couleur. C'est l'exact complément de {@code MistFogMixin} (qui, lui, ne
 * touche jamais au fog sous-marin) : les deux ne se marchent jamais dessus.
 */
@Mixin(BackgroundRenderer.class)
public abstract class DivingLampFogMixin {

    /** portée de vision sous l'eau à pleine puissance (blocs). */
    private static final float CLEAR_END = 96f;

    @Inject(method = "applyFog", at = @At("TAIL"))
    private static void harbor$diveClear(Camera camera, BackgroundRenderer.FogType fogType,
                                         float viewDistance, boolean thickFog, float tickDelta,
                                         CallbackInfo ci) {
        if (camera.getSubmersionType() != CameraSubmersionType.WATER) return;   // eau uniquement
        float g = DivingLampFx.glow();
        if (g < 0.02f) return;

        // on POUSSE le fog au loin (l'inverse de la brume) : proportionnel à la
        // puissance de la lampe, sans jamais resserrer si vanilla voit déjà plus loin.
        float clearEnd = MathHelper.lerp(g, 24f, CLEAR_END);
        float curEnd = RenderSystem.getShaderFogEnd();
        if (clearEnd > curEnd) {
            RenderSystem.setShaderFogStart(fogType == BackgroundRenderer.FogType.FOG_SKY ? 0f : clearEnd * 0.02f);
            RenderSystem.setShaderFogEnd(clearEnd);
            RenderSystem.setShaderFogShape(FogShape.SPHERE);
        }

        // et on éclaircit la couleur du fog : l'eau lointaine tire vers un cyan
        // clair plutôt que le noir/bleu sombre → sensation d'y voir.
        float lift = g * 0.55f;
        float[] col = RenderSystem.getShaderFogColor();
        RenderSystem.setShaderFogColor(
                MathHelper.lerp(lift, col[0], 0.32f),
                MathHelper.lerp(lift, col[1], 0.55f),
                MathHelper.lerp(lift, col[2], 0.72f),
                col[3]);
    }
}
