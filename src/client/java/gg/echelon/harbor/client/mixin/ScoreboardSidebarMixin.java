package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborSidebar;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.scoreboard.ScoreboardObjective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** la sidebar vanilla (rectangles gris) passe au panneau moderne DA Harbor. */
@Mixin(InGameHud.class)
public class ScoreboardSidebarMixin {

    @Inject(method = "renderScoreboardSidebar(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/scoreboard/ScoreboardObjective;)V",
            at = @At("HEAD"), cancellable = true)
    private void harbor$modernSidebar(DrawContext ctx, ScoreboardObjective objective, CallbackInfo ci) {
        HarborSidebar.render(ctx, objective);
        ci.cancel();
    }
}
