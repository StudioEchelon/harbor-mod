package gg.echelon.harbor.client.mixin;

import net.minecraft.client.gui.widget.TextFieldWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Constant;

/**
 * Surlignage de sélection à la DA Harbor : vert 0x5AE68C translucide au lieu du
 * bleu vanilla opaque. Vaut pour tous les champs de texte du jeu — cohérent.
 */
@Mixin(TextFieldWidget.class)
public abstract class TextFieldSelectionMixin {

    /** -16776961 == 0xFF0000FF (bleu vanilla) → vert Harbor translucide. */
    @ModifyConstant(method = "drawSelectionHighlight", constant = @Constant(intValue = -16776961))
    private int harbor$selectionColor(int vanilla) {
        return 0x805AE68C;
    }
}
