package gg.echelon.harbor.item;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.RumBottleEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/** Bouteille de rhum enflammée : se lance, explose en zone de flammes. */
public class RumBottleItem extends Item {

    public RumBottleItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        world.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_SNOWBALL_THROW,
                SoundCategory.PLAYERS, 0.8f, 0.7f);
        if (!world.isClient) {
            RumBottleEntity bottle = new RumBottleEntity(Harbor.RUM_BOTTLE_ENTITY, user, world);
            bottle.setVelocity(user, user.getPitch(), user.getYaw(), 0f, 1.1f, 2f);
            world.spawnEntity(bottle);
        }
        user.getItemCooldownManager().set(this, 12);
        if (!user.getAbilities().creativeMode) stack.decrement(1);
        return TypedActionResult.success(stack, world.isClient);
    }
}
