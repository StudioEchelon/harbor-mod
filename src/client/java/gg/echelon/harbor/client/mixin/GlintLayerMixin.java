package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.render.HarborGlintRender;
import net.minecraft.client.render.RenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * GLINT TEINTÉ — l'aiguillage. Quand un objet portant {@code harbor:glint_tint}
 * est en cours de rendu, les cinq accesseurs de layer de glint renvoient le
 * clone teinté au lieu du layer vanilla (cf. {@link HarborGlintRender}).
 *
 * <p>Injection au {@code RETURN} et pas au {@code HEAD} : la valeur de retour
 * <i>est</i> le layer vanilla à cloner, ce qui évite de le redemander depuis
 * l'injecteur (récursion) ou de shadow cinq champs privés.</p>
 *
 * <p>Hors rendu d'un objet teinté, {@code currentTint()} vaut 0 et la méthode
 * n'est pas modifiée : le reste du jeu garde son rendu vanilla.</p>
 */
@Mixin(RenderLayer.class)
public class GlintLayerMixin {

    private static void harbor$tint(CallbackInfoReturnable<RenderLayer> cir) {
        int t = HarborGlintRender.currentTint();
        if (t == 0) return;
        cir.setReturnValue(HarborGlintRender.tinted(cir.getReturnValue(), t));
    }

    /** objet tenu / au sol / inventaire (passe opaque). */
    @Inject(method = "getGlint", at = @At("RETURN"), cancellable = true)
    private static void harbor$getGlint(CallbackInfoReturnable<RenderLayer> cir) { harbor$tint(cir); }

    /** objet en passe translucide. */
    @Inject(method = "getGlintTranslucent", at = @At("RETURN"), cancellable = true)
    private static void harbor$getGlintTranslucent(CallbackInfoReturnable<RenderLayer> cir) { harbor$tint(cir); }

    /** objet porté par une entité. */
    @Inject(method = "getEntityGlint", at = @At("RETURN"), cancellable = true)
    private static void harbor$getEntityGlint(CallbackInfoReturnable<RenderLayer> cir) { harbor$tint(cir); }

    /** modèles builtin (trident, longue-vue…). */
    @Inject(method = "getDirectEntityGlint", at = @At("RETURN"), cancellable = true)
    private static void harbor$getDirectEntityGlint(CallbackInfoReturnable<RenderLayer> cir) { harbor$tint(cir); }

    /** armure portée. */
    @Inject(method = "getArmorEntityGlint", at = @At("RETURN"), cancellable = true)
    private static void harbor$getArmorEntityGlint(CallbackInfoReturnable<RenderLayer> cir) { harbor$tint(cir); }
}
