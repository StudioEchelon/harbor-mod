package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.ClientProfiles;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * SKIN HARBOR : si le joueur a choisi un skin du pack dans son profil, il
 * remplace la texture Mojang au rendu. La cape et le modèle (Steve/Alex)
 * d'origine sont conservés — on ne substitue que le corps.
 *
 * <p>Sans choix (cas par défaut) le mixin ne fait rien : aucun surcoût, et le
 * skin du compte reste celui affiché.</p>
 */
@Mixin(AbstractClientPlayerEntity.class)
public abstract class PlayerSkinMixin {

    @Inject(method = "getSkinTextures", at = @At("RETURN"), cancellable = true)
    private void harbor$skin(CallbackInfoReturnable<SkinTextures> cir) {
        AbstractClientPlayerEntity self = (AbstractClientPlayerEntity) (Object) this;
        Identifier tex = ClientProfiles.skinTexture(self.getUuid());
        if (tex == null) return;
        SkinTextures s = cir.getReturnValue();
        if (s == null) return;
        cir.setReturnValue(new SkinTextures(tex, null, s.capeTexture(), s.elytraTexture(),
                s.model(), false));
    }
}
