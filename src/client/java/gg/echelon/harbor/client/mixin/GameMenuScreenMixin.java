package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborPauseScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.GameMenuScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Échap ouvre le menu pause HARBOR à la place du vanilla (sauf F3+Échap). */
@Mixin(GameMenuScreen.class)
public class GameMenuScreenMixin {

    @Shadow @Final private boolean showMenu;

    @Inject(method = "init", at = @At("HEAD"), cancellable = true)
    private void harbor$replace(CallbackInfo ci) {
        if (!showMenu) return;   // F3+Échap : pause silencieuse vanilla
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> client.setScreen(new HarborPauseScreen()));
        ci.cancel();
    }
}
