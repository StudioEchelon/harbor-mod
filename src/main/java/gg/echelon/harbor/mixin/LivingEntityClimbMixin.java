package gg.echelon.harbor.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * ÉCHELLES RAPIDES : après le clamp d'escalade vanilla
 * ({@code LivingEntity.applyClimbingSpeed}), on rehausse la vitesse de montée
 * si l'entité grimpe une échelle Harbor (fer/or/diamant). Toute la logique est
 * dans {@link gg.echelon.harbor.game.HarborLadders#boostClimb}.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityClimbMixin {

    @ModifyReturnValue(method = "applyClimbingSpeed", at = @At("RETURN"))
    private Vec3d harbor$fastLadder(Vec3d motion) {
        return gg.echelon.harbor.game.HarborLadders.boostClimb((LivingEntity) (Object) this, motion);
    }
}
