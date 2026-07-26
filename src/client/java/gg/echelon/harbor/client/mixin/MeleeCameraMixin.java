package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.MeleeFeel;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * SHAKE D'IMPACT au corps-à-corps : léger bruit yaw+pitch amorti + micro-punch,
 * appliqué à la caméra uniquement (la visée réelle du joueur n'est pas touchée).
 * Calqué sur {@code GunCameraMixin} ; les deux coexistent (kick arme à feu +
 * shake mêlée s'additionnent naturellement).
 */
@Mixin(Camera.class)
public abstract class MeleeCameraMixin {

    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow public abstract float getYaw();
    @Shadow public abstract float getPitch();

    @Inject(method = "update", at = @At("TAIL"))
    private void harbor$meleeShake(BlockView area, Entity focusedEntity, boolean thirdPerson,
                                   boolean inverseView, float tickDelta, CallbackInfo ci) {
        if (thirdPerson) return;
        float yaw = MeleeFeel.shakeYaw();
        float pitch = MeleeFeel.shakePitch() - MeleeFeel.cameraPunch();
        if (yaw != 0f || pitch != 0f) setRotation(getYaw() + yaw, getPitch() + pitch);
    }
}
