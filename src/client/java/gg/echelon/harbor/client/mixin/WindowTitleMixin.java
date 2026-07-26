package gg.echelon.harbor.client.mixin;

import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * TITRE DE LA FENÊTRE — le jeu rappelle {@link Window#setTitle(String)} à
 * chaque changement d'état (menu, monde, "Minecraft* 1.21.1"…) et écrase donc
 * tout titre qu'on poserait une seule fois via GLFW. On intercepte donc
 * l'argument à la source : quoi que MC veuille afficher, la barre dit "Harbor".
 */
@Mixin(Window.class)
public class WindowTitleMixin {

    @ModifyVariable(method = "setTitle", at = @At("HEAD"), argsOnly = true)
    private String harbor$forceTitle(String original) {
        return gg.echelon.harbor.client.WindowBranding.TITLE;
    }
}
