package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborLoadingArt;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chargement du monde (rejoindre le VRAI serveur) = « ARRIVÉE AU PORT »
 * (blason Harbor). {@code DownloadingTerrainScreen} n'a pas de {@code render}
 * propre (il hérite tel quel de {@link Screen}), donc on mixe {@link Screen}
 * lui-même avec une garde {@code instanceof} — la garde limite tout le reste
 * (les 35 autres écrans vanilla) à zéro coût : l'{@code instanceof} échoue et
 * on ressort immédiatement.
 *
 * <p>⚠️ Un {@code @Mixin(Screen.class)} ne peut PAS déclarer
 * {@code extends Screen} : le tisseur exige que la superclasse du mixin soit
 * strictement AU-DESSUS de la cible dans la hiérarchie (comme
 * {@code ConnectScreenMixin extends Screen} qui cible {@code ConnectScreen},
 * une sous-classe) — ici cible = superclasse, ce qui lève
 * {@code InvalidMixinException}. On accède donc aux champs de {@code Screen}
 * via {@code @Shadow} plutôt que par héritage. {@code DownloadingTerrainScreen}
 * n'a aucun widget interactif (pas de bouton Annuler comme sur
 * {@code ConnectScreen}) : pas besoin de rejouer le rendu des enfants.
 */
@Mixin(Screen.class)
public abstract class DownloadingTerrainScreenMixin {

    @Shadow protected int width;
    @Shadow protected int height;
    @Shadow protected TextRenderer textRenderer;

    @Unique private long harbor$openedAt;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void harbor$render(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (!(((Object) this) instanceof DownloadingTerrainScreen)) return;

        if (harbor$openedAt == 0) harbor$openedAt = Util.getMeasuringTimeMs();
        long elapsed = Util.getMeasuringTimeMs() - harbor$openedAt;

        HarborLoadingArt.render(ctx, this.textRenderer, this.width, this.height, null, elapsed);
        ci.cancel();
    }
}
