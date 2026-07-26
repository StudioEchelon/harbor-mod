package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.FontSmoothing;
import net.minecraft.client.font.FontStorage;
import net.minecraft.client.font.GlyphRenderer;
import net.minecraft.client.font.RenderableGlyph;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** marque les atlas créés par les fonts harbor:* pour le lissage sélectif. */
@Mixin(FontStorage.class)
public abstract class FontStorageMixin {

    @Shadow @Final private Identifier id;

    @Inject(method = "getGlyphRenderer(Lnet/minecraft/client/font/RenderableGlyph;)Lnet/minecraft/client/font/GlyphRenderer;",
            at = @At("HEAD"))
    private void harbor$markFont(RenderableGlyph glyph, CallbackInfoReturnable<GlyphRenderer> cir) {
        FontSmoothing.SMOOTH_CURRENT_FONT.set("harbor".equals(id.getNamespace()));
    }
}
