package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TOASTS HARBOR : la plaque de bois pixelisée des notifications (recette
 * débloquée, avancement, tutoriel, système) est remplacée par un panneau SDF
 * navy à ombre douce et liseré vert Harbor — même recette que le tooltip
 * custom. Un seul point d'entrée : toutes les textures de sprite « toast/… »
 * sont interceptées, quel que soit le type de toast.
 */
@Mixin(DrawContext.class)
public abstract class ToastBackgroundMixin {

    @Inject(method = "drawGuiTexture(Lnet/minecraft/util/Identifier;IIII)V",
            at = @At("HEAD"), cancellable = true)
    private void harbor$toastPanel(Identifier texture, int x, int y, int w, int h, CallbackInfo ci) {
        if (!texture.getPath().startsWith("toast/")) return;
        ci.cancel();
        DrawContext ctx = (DrawContext) (Object) this;
        HarborShaders.rrect(ctx, x, y + 2, w, h, 10, 0x66040709, 4f, 0);          // ombre douce
        HarborShaders.rrect(ctx, x, y, w, h, 10, 0xF20D181E, 0, 0, 0.06f);        // corps navy
        HarborShaders.outline(ctx, x, y, w, h, 10, 1.2f, 0x505AE68C);             // liseré océan
        HarborShaders.rrect(ctx, x + 4, y + 1.5f, w - 8, 2f, 1f, 0x1EFFFFFF);     // reflet
    }
}
