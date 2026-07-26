package gg.echelon.harbor.client.mixin;

import net.minecraft.client.font.GlyphAtlasTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TEXTE LISSE façon ModernUI : les atlas de glyphes des fonts harbor:* passent
 * en filtrage BILINÉAIRE — combiné à l'oversample élevé des TTF, le texte
 * devient antialiasé comme sur un site web. La font pixel vanilla (HUD, chat)
 * garde son nearest NET (drapeau posé par FontStorageMixin).
 */
@Mixin(GlyphAtlasTexture.class)
public abstract class FontSmoothingMixin {

    @Inject(method = "<init>", at = @At("TAIL"))
    private void harbor$smooth(CallbackInfo ci) {
        if (gg.echelon.harbor.client.FontSmoothing.SMOOTH_CURRENT_FONT.get()) {
            ((GlyphAtlasTexture) (Object) this).setFilter(true, false);
        }
    }
}
