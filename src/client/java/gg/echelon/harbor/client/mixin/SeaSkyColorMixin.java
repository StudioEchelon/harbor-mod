package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.fx.SeaSky;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ZÉNITH cyan en Haute Mer. On repasse APRÈS getSkyColor et on reteinte la
 * couleur du haut du ciel (le vanilla la dégrade déjà vers l'horizon). Hors
 * {@code harbor:hautemer}, on ne touche à rien.
 */
@Mixin(ClientWorld.class)
public abstract class SeaSkyColorMixin {

    @Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true)
    private void harbor$seaZenith(Vec3d cameraPos, float tickDelta,
                                  CallbackInfoReturnable<Vec3d> cir) {
        if (!SeaSky.isSeaWorld((ClientWorld) (Object) this)) return;
        Vec3d v = cir.getReturnValue();
        float[] c = SeaSky.tintSky(v.x, v.y, v.z);
        cir.setReturnValue(new Vec3d(c[0], c[1], c[2]));
    }
}
