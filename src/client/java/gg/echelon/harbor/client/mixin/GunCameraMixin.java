package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.GunFeel;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Recul visuel au tir : petit kick de pitch (1-2°) récupéré en ~120 ms,
 *  purement caméra — la visée réelle du joueur n'est pas modifiée. */
@Mixin(Camera.class)
public abstract class GunCameraMixin {

    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow public abstract float getYaw();
    @Shadow public abstract float getPitch();

    @Inject(method = "update", at = @At("TAIL"))
    private void harbor$gunKick(BlockView area, Entity focusedEntity, boolean thirdPerson,
                                boolean inverseView, float tickDelta, CallbackInfo ci) {
        if (thirdPerson) return;
        float kick = GunFeel.cameraKick();
        if (kick != 0f) setRotation(getYaw(), getPitch() - kick);
    }
}
