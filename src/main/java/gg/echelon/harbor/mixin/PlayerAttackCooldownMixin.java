package gg.echelon.harbor.mixin;

import gg.echelon.harbor.game.HarborWeapons.HarborWeapon;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.SwordItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * PvP FAÇON 1.7 pour les armes Harbor : neutralise le cooldown d'attaque 1.9.
 *
 * <p>{@link PlayerEntity#getAttackCooldownProgress(float)} pilote l'indicateur
 * de charge ET le gating des coups pleins (sweep, crit, dégâts pleins). En
 * renvoyant {@code 1.0f} dès qu'une ÉPÉE est en main, on rend chaque clic
 * « plein » — clic-spam autorisé, comme en 1.7.</p>
 *
 * <p>La condition couvre TOUTES les épées : les {@link SwordItem} vanilla, les
 * épées-gemmes et les armes Harbor ({@link HarborWeapon}) — qui héritent déjà de
 * {@link SwordItem} mais on garde le test explicite pour la robustesse. Les
 * pioches, haches-outils et autres items gardent le cooldown 1.9 vanilla.</p>
 */
@Mixin(PlayerEntity.class)
public abstract class PlayerAttackCooldownMixin {

    @Inject(method = "getAttackCooldownProgress", at = @At("HEAD"), cancellable = true)
    private void harbor$noCooldownForWeapons(float baseTime, CallbackInfoReturnable<Float> cir) {
        PlayerEntity self = (PlayerEntity) (Object) this;
        var item = self.getMainHandStack().getItem();
        // épées vanilla + gemmes (SwordItem) ET armes Harbor à moveset → spam-click plein dégât
        if (item instanceof SwordItem || item instanceof HarborWeapon) {
            cir.setReturnValue(1.0f);
        }
    }
}
