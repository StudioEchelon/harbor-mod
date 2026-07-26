package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.TabListHud;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.PlayerListHud;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScoreboardObjective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TABLIST HARBOR : le rendu vanilla de la liste des joueurs (touche Tab) est
 * intégralement annulé et remplacé par {@link TabListHud} (pont de navire SDF).
 * On garde le HUD vanilla comme "trigger" (il n'est rendu que touche enfoncée),
 * donc aucune keybinding à gérer côté mod.
 */
@Mixin(PlayerListHud.class)
public abstract class PlayerListHudMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void harbor$render(DrawContext ctx, int scaledWindowWidth,
                               Scoreboard scoreboard, ScoreboardObjective objective, CallbackInfo ci) {
        ci.cancel();
        TabListHud.render(ctx);
    }
}
