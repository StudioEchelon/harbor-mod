package gg.echelon.harbor.client.mixin;

import net.minecraft.client.gui.widget.TextFieldWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** accès aux bornes de sélection du champ de saisie (privées en vanilla). */
@Mixin(TextFieldWidget.class)
public interface TextFieldWidgetAccessor {

    @Accessor("selectionStart")
    int harbor$selectionStart();

    @Accessor("selectionEnd")
    int harbor$selectionEnd();

    @Accessor("firstCharacterIndex")
    int harbor$firstCharacterIndex();
}
