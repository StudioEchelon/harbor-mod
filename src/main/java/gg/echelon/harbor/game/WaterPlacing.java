package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PlaceableOnWaterItem;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * PONTONS UNIVERSELS : n'importe quel bloc vanilla auto-portant (planches,
 * troncs, coffres, fours, tables, barrières, dalles…) se pose DIRECTEMENT
 * sur l'eau — le bloc remplace l'eau de surface, façon ponton. Une seule
 * mécanique, toute la panoplie vanilla.
 */
public final class WaterPlacing {

    private WaterPlacing() {}

    public static void init() {
        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!(stack.getItem() instanceof BlockItem bi)
                    || stack.getItem() instanceof PlaceableOnWaterItem) {
                return TypedActionResult.pass(stack);
            }
            // vise-t-on une surface d'eau ?
            HitResult hit = player.raycast(5.0, 0f, true);
            if (!(hit instanceof BlockHitResult bhr)) return TypedActionResult.pass(stack);
            BlockPos pos = bhr.getBlockPos();
            if (!world.getFluidState(pos).isIn(FluidTags.WATER)
                    || !world.getFluidState(pos.up()).isEmpty()) {
                return TypedActionResult.pass(stack);
            }

            // pose dans le bloc d'eau de surface (remplaçable) — état/facing/sons vanilla
            BlockHitResult placeHit = new BlockHitResult(
                    new Vec3d(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5), Direction.UP, pos, false);
            ItemPlacementContext ctx = new ItemPlacementContext(player, hand, stack, placeHit);
            var result = bi.place(ctx);
            if (result.isAccepted()) {
                return TypedActionResult.success(stack, world.isClient);
            }
            return TypedActionResult.pass(stack);
        });
    }
}
