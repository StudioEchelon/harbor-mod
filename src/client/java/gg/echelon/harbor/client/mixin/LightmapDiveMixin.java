package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.fx.DivingLampFx;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * LAMPE DE PLONGÉE — relève la LUMINOSITÉ de la lightmap quand la lampe/les
 * phares sont actifs, pour que les surfaces proches redeviennent visibles dans
 * le noir sous-marin. Même point d'injection et même logique « une passe 16×16
 * + un upload par tick » que {@code LightmapColorMixin} (négligeable) : vanilla
 * repart d'une texture neuve à chaque recalcul, donc AUCUNE accumulation.
 *
 * <p>On n'éclaircit QUE les texels sombres (pondéré par 1−luminance) : le plein
 * jour sous une eau peu profonde n'est pas surexposé, seule la pénombre est
 * levée. Zéro coût serveur.</p>
 */
@Mixin(LightmapTextureManager.class)
public abstract class LightmapDiveMixin {

    @Shadow @Final private NativeImage image;
    @Shadow @Final private NativeImageBackedTexture texture;

    /** relèvement maxi de la pénombre (0..1). */
    private static final float DIVE_LIFT = 0.62f;

    @Inject(method = "update", at = @At("TAIL"))
    private void harbor$diveBrighten(float delta, CallbackInfo ci) {
        float g = DivingLampFx.glow();
        if (g < 0.02f) return;
        float lift = g * DIVE_LIFT;

        NativeImage img = this.image;
        int w = img.getWidth(), h = img.getHeight();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = img.getColor(x, y);          // ABGR : R=bits0-7, A=bits24-31
                int a = c & 0xFF000000;
                int r = c & 0xFF, gg = (c >> 8) & 0xFF, b = (c >> 16) & 0xFF;

                float lum = (r * 0.30f + gg * 0.59f + b * 0.11f) / 255f;
                float k = lift * (1f - lum);         // les texels sombres montent le plus
                if (k <= 0.004f) continue;

                r = (int) (r + (255 - r) * k);
                gg = (int) (gg + (255 - gg) * k);
                b = (int) (b + (255 - b) * k);
                img.setColor(x, y, a | (b << 16) | (gg << 8) | r);
            }
        }
        this.texture.upload();
    }
}
