package gg.echelon.harbor.mixin;

import gg.echelon.harbor.game.Fishing;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.item.FishingRodItem;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * APPÂTS SUR LA CANNE VANILLA — l'appât monté sur la canne (composant
 * {@code Fishing}) dope les niveaux effectifs d'Appât/Mer de chance du bouchon
 * au LANCER (1 lure ≈ −5 s d'attente ; luck = table trésor vanilla). La
 * consommation à la prise passe par {@code Fishing.onVanillaCatch} (delta de
 * stat FISH_CAUGHT), pas par ce mixin.
 */
@Mixin(FishingBobberEntity.class)
public abstract class FishingBobberBaitMixin {

    @Shadow @Final @Mutable private int luckBonus;
    @Shadow @Final @Mutable private int waitTimeReductionTicks;

    @Inject(method = "<init>(Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/world/World;II)V",
            at = @At("TAIL"))
    private void harbor$applyBait(PlayerEntity thrower, World world, int luck, int lure, CallbackInfo ci) {
        ItemStack rod = thrower.getMainHandStack();
        if (!(rod.getItem() instanceof FishingRodItem)) rod = thrower.getOffHandStack();
        if (!(rod.getItem() instanceof FishingRodItem)) return;
        Fishing.Bait bait = Fishing.baitOf(rod);
        if (bait == null) return;
        this.waitTimeReductionTicks = this.waitTimeReductionTicks + bait.lure * 30;
        this.luckBonus = this.luckBonus + bait.luck;
    }
}
