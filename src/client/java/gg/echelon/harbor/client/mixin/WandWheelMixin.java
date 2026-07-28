package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.fx.CannonAimFx;
import gg.echelon.harbor.game.MasonWand;
import gg.echelon.harbor.network.CannonActionPayload;
import gg.echelon.harbor.network.WandModePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Mouse;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ⇧ + MOLETTE : règle la BAGUETTE DU CHARPENTIER (mode, ou taille en tenant
 * aussi la touche de sprint) et, quand on est au POSTE DE TIR d'un canon,
 * change de munition.
 *
 * <p>Le hook n'annule la molette QUE dans ces cas précis : partout ailleurs la
 * barre d'action vanilla continue de défiler normalement. On sonde
 * {@code onMouseScroll(long, double, double)} — méthode privée de {@link Mouse},
 * ciblable par mixin ; le 3ᵉ paramètre est le cran vertical.
 */
@Mixin(Mouse.class)
public class WandWheelMixin {

    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void harbor$wheel(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (vertical == 0) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.currentScreen != null) return;
        byte dir = (byte) (vertical > 0 ? 1 : -1);

        // ── poste de tir : la molette choisit la munition ──────────────
        if (CannonAimFx.isManning()) {
            ClientPlayNetworking.send(new CannonActionPayload(CannonActionPayload.OP_CYCLE_AMMO, dir, 0));
            ci.cancel();
            return;
        }

        if (!mc.player.isSneaking()) return;
        boolean wand = mc.player.getMainHandStack().getItem() == MasonWand.WAND
                || mc.player.getOffHandStack().getItem() == MasonWand.WAND;
        if (!wand) return;
        boolean sizeMode = mc.options.sprintKey.isPressed();
        ClientPlayNetworking.send(new WandModePayload(
                sizeMode ? WandModePayload.OP_SIZE : WandModePayload.OP_MODE, dir));
        ci.cancel();
    }

    /**
     * FEU au poste de tir : la pression est captée ICI et pas au tick client,
     * parce que {@code MinecraftClient#handleInputEvents} vide la file de
     * {@code useKey.wasPressed()} AVANT {@code END_CLIENT_TICK} — un sondage au
     * tick ne verrait jamais le clic. Le clic droit est consommé pendant qu'on
     * tient la pièce : c'est le canon qui répond, pas la main du joueur.
     */
    @Inject(method = "onMouseButton", at = @At("HEAD"), cancellable = true)
    private void harbor$fire(long window, int button, int action, int mods, CallbackInfo ci) {
        if (action != GLFW.GLFW_PRESS || button != GLFW.GLFW_MOUSE_BUTTON_RIGHT) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null || mc.player == null || !CannonAimFx.isManning()) return;
        ClientPlayNetworking.send(new CannonActionPayload(CannonActionPayload.OP_FIRE, (byte) 0, 0));
        ci.cancel();
    }
}
