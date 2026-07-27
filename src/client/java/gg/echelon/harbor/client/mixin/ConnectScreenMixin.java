package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborConnectArt;
import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Connexion au serveur = « LEVÉE DE L'ANCRE » (billet d'embarquement Harbor). */
@Mixin(ConnectScreen.class)
public abstract class ConnectScreenMixin extends Screen {

    @Shadow private Text status;

    @Unique private long harbor$openedAt;

    protected ConnectScreenMixin(Text title) { super(title); }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void harbor$render(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (harbor$openedAt == 0) harbor$openedAt = Util.getMeasuringTimeMs();
        HarborConnectArt.render(ctx, textRenderer, width, height, status, harbor$openedAt);
        // les enfants (bouton Annuler, déjà restylé par PressableWidgetMixin)
        for (var child : children()) if (child instanceof Drawable d) d.render(ctx, mouseX, mouseY, delta);
        ci.cancel();
    }
}
