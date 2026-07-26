package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.fx.ColoredLightFx;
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
 * LUMIÈRE COLORÉE — teinte de la lightmap (approche « Better Lightmap »).
 *
 * <p>Minecraft n'a pas de light engine coloré : la lightmap est une unique
 * texture 16×16 indexée par (niveau de lumière bloc, niveau de lumière ciel),
 * partagée par toute la scène. Il n'existe aucun canal de couleur par-position
 * dans le pipeline vanilla sans shader (Iris/Sodium exclus ici).</p>
 *
 * <p>La seule teinte réaliste et propre est donc globale, portée par <b>l'axe
 * de lumière-bloc</b> de la lightmap : quand on est près d'une source colorée,
 * les surfaces éclairées par la lumière-bloc (torches/lampes) prennent la teinte
 * de la source, tandis que les surfaces éclairées par le ciel (plein jour)
 * restent neutres. C'est exactement le comportement attendu — une lampe rouge
 * baigne réellement de rouge les surfaces qu'elle éclaire, de jour comme de
 * nuit, sans halo « sale » ni géométrie additive.</p>
 *
 * <p>On s'injecte au TAIL de {@code update(float)} : vanilla ne recalcule la
 * lightmap que lorsqu'elle est {@code dirty} (≈20 Hz, une fois par tick), en
 * repartant à chaque fois d'une texture neuve — donc pas d'accumulation de
 * teinte. On repasse alors sur les 256 texels et on ré-upload. Coût : une passe
 * 16×16 + un upload d'une texture 16×16 par tick → négligeable.</p>
 *
 * <p>Inspiration : approche lightmap-tint documentée par LambDynamicLights
 * (injection dans le pipeline de lumière vanilla) et le mod Better Lightmap.
 * Aucune ligne copiée — réécriture propre, licence du projet Harbor.</p>
 */
@Mixin(LightmapTextureManager.class)
public abstract class LightmapColorMixin {

    @Shadow @Final private NativeImage image;
    @Shadow @Final private NativeImageBackedTexture texture;

    /** profondeur max de désaturation vers la couleur source (0..1). */
    private static final float TINT_DEPTH = 1.0f;   // saturation poussée (était 0.85)
    /** part de lumière-ciel qui « lave » la teinte (1 = le plein jour l'annule). */
    private static final float SKY_WASH = 0.78f;   // le jour lave un peu moins (était 0.88)

    @Inject(method = "update", at = @At("TAIL"))
    private void harbor$tintColoredLight(float delta, CallbackInfo ci) {
        float strength = ColoredLightFx.tintStrength();
        if (strength <= 0.002f) return;   // aucune source colorée proche : vanilla intact

        // couleur cible normalisée (composante dominante = 1) → ne noircit pas
        float tr = ColoredLightFx.tintR();
        float tg = ColoredLightFx.tintG();
        float tb = ColoredLightFx.tintB();

        NativeImage img = this.image;
        int w = img.getWidth(), h = img.getHeight();
        for (int y = 0; y < h; y++) {           // y = niveau de lumière ciel
            float sky = y / (float) (h - 1);
            float skyWash = 1f - SKY_WASH * sky;
            if (skyWash <= 0f) continue;         // plein ciel : teinte annulée
            for (int x = 0; x < w; x++) {        // x = niveau de lumière bloc
                float bl = x / (float) (w - 1);
                float k = bl * skyWash * strength;   // poids : bloc-dominant, hors ciel
                if (k <= 0.004f) continue;

                int c = img.getColor(x, y);          // ABGR : R=bits0-7, A=bits24-31
                int a = c & 0xFF000000;
                int r = c & 0xFF, g = (c >> 8) & 0xFF, b = (c >> 16) & 0xFF;

                float depth = k * TINT_DEPTH;
                // module chaque canal vers la couleur source (canal dominant inchangé)
                r = (int) (r * (1f - depth * (1f - tr)));
                g = (int) (g * (1f - depth * (1f - tg)));
                b = (int) (b * (1f - depth * (1f - tb)));

                img.setColor(x, y, a | (b << 16) | (g << 8) | r);
            }
        }
        this.texture.upload();
    }
}
