package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.fx.OceanRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** « Prendre la vague » : la caméra monte/descend avec la houle quand on est dans l'eau ou en bateau. */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow protected abstract void setPos(double x, double y, double z);
    @Shadow public abstract Vec3d getPos();

    @Inject(method = "update", at = @At("TAIL"))
    private void harbor$rideTheSwell(BlockView area, Entity focusedEntity, boolean thirdPerson,
                                     boolean inverseView, float tickDelta, CallbackInfo ci) {
        float off = OceanRenderer.cameraWaveOffset(focusedEntity);
        if (off != 0f) {
            Vec3d p = getPos();
            setPos(p.x, p.y + off, p.z);
        }
    }
}
