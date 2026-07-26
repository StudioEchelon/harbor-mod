package gg.echelon.harbor.item;

import gg.echelon.harbor.HarborSubmarine;
import gg.echelon.harbor.entity.SubmarineEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.List;

/**
 * SOUS-MARIN (item) : clic droit sur l'eau → mise à l'eau de l'entité.
 * Sneak + coup sur un sous-marin vide pour le remballer.
 */
public class SubmarineItem extends Item {

    public SubmarineItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        BlockHitResult hit = raycast(world, user, RaycastContext.FluidHandling.SOURCE_ONLY);
        if (hit.getType() != HitResult.Type.BLOCK
                || !world.getFluidState(hit.getBlockPos()).isIn(FluidTags.WATER)) {
            return TypedActionResult.pass(stack);
        }

        if (!world.isClient) {
            SubmarineEntity sub = new SubmarineEntity(HarborSubmarine.SUBMARINE, world);
            Vec3d pos = hit.getPos();
            sub.setPosition(pos.x, pos.y - 0.4, pos.z);
            sub.setYaw(user.getYaw());
            if (!world.isSpaceEmpty(sub, sub.getBoundingBox())) {
                user.sendMessage(Text.literal("§7Pas la place pour le mettre à l'eau ici."), true);
                return TypedActionResult.fail(stack);
            }
            world.spawnEntity(sub);
            world.playSound(null, BlockPos.ofFloored(pos), SoundEvents.ENTITY_GENERIC_SPLASH,
                    SoundCategory.PLAYERS, 1f, 0.8f);
            if (!user.getAbilities().creativeMode) stack.decrement(1);
        }
        return TypedActionResult.success(stack);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Clic droit sur l'eau pour le mettre à l'eau."));
        tooltip.add(Text.literal("§3Protège de la pression jusqu'à 200 m."));
    }
}
