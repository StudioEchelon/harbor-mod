package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.PvpHuds;
import net.minecraft.client.Mouse;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Compteur de CPS : chaque PRESSION de bouton de souris est horodatée pour
 * {@link PvpHuds} (fenêtre glissante d'1 s).
 *
 * <p>Hook sur {@code Mouse#onMouseButton(long, int, int, int)} — signature
 * vérifiée dans les mappings Yarn 1.21.1+build.3 ({@code method_1601},
 * descripteur {@code (JIII)V}), pas devinée. On injecte en HEAD sans rien
 * annuler : purement observationnel.
 *
 * <p>Pourquoi un mixin et pas un sondage de {@code attackKey} au tick : une
 * touche sondée rate les clics multiples d'un même tick, et
 * {@code KeyBinding#wasPressed()} CONSOMME la pression — l'appeler volerait
 * les clics à vanilla et casserait l'attaque.
 */
@Mixin(Mouse.class)
public class MouseClickMixin {

    @Inject(method = "onMouseButton", at = @At("HEAD"))
    private void harbor$countCps(long window, int button, int action, int mods, CallbackInfo ci) {
        if (action == GLFW.GLFW_PRESS) PvpHuds.onMousePress(button);
    }
}
