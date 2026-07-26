package gg.echelon.harbor.item;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

/**
 * POUDRE : ultime broyat du marteau. Clic droit sur une source d'eau →
 * boule d'argile. Tamisable aussi (os broyé, redstone…).
 */
public class DustItem extends Item {

    public DustItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity player, Hand hand) {
        ItemStack stack = player.getStackInHand(hand);
        HitResult hit = raycast(world, player, RaycastContext.FluidHandling.SOURCE_ONLY);
        if (hit.getType() != HitResult.Type.BLOCK) return TypedActionResult.pass(stack);
        var pos = ((net.minecraft.util.hit.BlockHitResult) hit).getBlockPos();
        if (!world.getFluidState(pos).isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
            return TypedActionResult.pass(stack);
        }
        if (!world.isClient) {
            if (!player.isCreative()) stack.decrement(1);
            player.getInventory().offerOrDrop(new ItemStack(Items.CLAY_BALL));
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_SPLASH, SoundCategory.PLAYERS, 0.7f, 1.2f);
        }
        return TypedActionResult.success(stack, world.isClient);
    }
}
