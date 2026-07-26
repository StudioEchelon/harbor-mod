package gg.echelon.harbor.item;

import gg.echelon.harbor.HarborFoods;
import gg.echelon.harbor.entity.CoconutEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/**
 * NOIX ENTIÈRE : trop dure pour être mangée telle quelle. On la lance (clic
 * droit) — elle éclate en deux moitiés comestibles, parfois avec du lait.
 * Accroupi + clic droit : on la casse à la main sur place (bruyant, sans
 * les dégâts) pour ceux qui veulent juste manger.
 */
public class WholeCoconutItem extends Item {

    public WholeCoconutItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);

        // ouverture à la main : pas de projectile, juste les moitiés
        if (user.isSneaking()) {
            if (!world.isClient) {
                stack.decrementUnlessCreative(1, user);
                user.getInventory().offerOrDrop(
                        new ItemStack(HarborFoods.COCONUT, 2));
                if (world.random.nextFloat() < 0.20f) {
                    user.getInventory().offerOrDrop(new ItemStack(HarborFoods.COCONUT_MILK, 1));
                }
                world.playSound(null, user.getX(), user.getY(), user.getZ(),
                        SoundEvents.BLOCK_BAMBOO_BREAK, SoundCategory.PLAYERS, 1f, 0.7f);
            }
            user.getItemCooldownManager().set(this, 10);
            return TypedActionResult.success(stack, world.isClient);
        }

        world.playSound(null, user.getX(), user.getY(), user.getZ(),
                SoundEvents.ENTITY_SNOWBALL_THROW, SoundCategory.PLAYERS, 0.7f,
                0.5f / (world.getRandom().nextFloat() * 0.4f + 0.8f));
        if (!world.isClient) {
            CoconutEntity coco = new CoconutEntity(world, user);
            coco.setItem(stack);
            // un peu mou : c'est lourd, ça ne file pas comme une flèche
            coco.setVelocity(user, user.getPitch(), user.getYaw(), 0f, 1.15f, 1.0f);
            world.spawnEntity(coco);
        }
        user.incrementStat(Stats.USED.getOrCreateStat(this));
        stack.decrementUnlessCreative(1, user);
        user.getItemCooldownManager().set(this, 8);
        return TypedActionResult.success(stack, world.isClient);
    }
}
