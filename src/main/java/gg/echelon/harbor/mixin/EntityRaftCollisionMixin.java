package gg.echelon.harbor.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Branche la collision PAR BLOC des rafts (RaftCollisions) dans le moteur de
 * collision : après l'ajustement vanilla (blocs monde + entités), le mouvement
 * est re-clippé contre les cubes des rafts proches. Client et serveur.
 */
@Mixin(Entity.class)
public abstract class EntityRaftCollisionMixin {

    @ModifyReturnValue(method = "adjustMovementForCollisions(Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/Vec3d;",
            at = @At("RETURN"))
    private Vec3d harbor$raftCollide(Vec3d adjusted) {
        return gg.echelon.harbor.game.RaftCollisions.adjust((Entity) (Object) this, adjusted);
    }
}
