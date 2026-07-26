package gg.echelon.harbor.mixin;

import gg.echelon.harbor.game.Diet;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Branche le RÉGIME du marin sur la consommation de nourriture, côté serveur
 * uniquement. {@code eatFood} est appelé sur les deux côtés ; on ne garde que
 * le joueur serveur pour éviter la désync.
 */
@Mixin(LivingEntity.class)
public class LivingEntityEatMixin {

    @Inject(method = "eatFood", at = @At("HEAD"))
    private void harbor$onEat(World world, ItemStack stack, FoodComponent food,
                             CallbackInfoReturnable<ItemStack> cir) {
        if (!world.isClient && (Object) this instanceof ServerPlayerEntity pl) {
            Diet.onEat(pl, stack);
        }
    }
}
