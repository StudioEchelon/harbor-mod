package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborTitleScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Remplace l'écran titre vanilla par le menu Harbor. */
@Mixin(MinecraftClient.class)
public abstract class TitleScreenMixin {

    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen harbor$swapTitle(Screen screen) {
        if (screen instanceof TitleScreen) return new HarborTitleScreen();
        return screen;
    }
}
