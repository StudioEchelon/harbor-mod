package gg.echelon.harbor.item;

import gg.echelon.harbor.entity.InkBombEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/** Bombe de calamar : lancée au clic droit, elle éclate en nuage d'encre. */
public class InkBombItem extends Item {

    /** cooldown de lancer (1 s) : pas de tapis d'encre au spam. */
    private static final int THROW_COOLDOWN = 20;

    public InkBombItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (user.getItemCooldownManager().isCoolingDown(this)) {
            return TypedActionResult.fail(stack);
        }
        world.playSound(null, user.getX(), user.getY(), user.getZ(),
                SoundEvents.ENTITY_SNOWBALL_THROW, SoundCategory.PLAYERS, 0.8f, 0.6f);
        if (!world.isClient) {
            InkBombEntity bomb = new InkBombEntity(world, user);
            bomb.setItem(stack);
            bomb.setVelocity(user, user.getPitch(), user.getYaw(), 0f, 1.3f, 1.0f);
            world.spawnEntity(bomb);
        }
        user.incrementStat(Stats.USED.getOrCreateStat(this));
        stack.decrementUnlessCreative(1, user);
        user.getItemCooldownManager().set(this, THROW_COOLDOWN);
        return TypedActionResult.success(stack, world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("🦑 Nuage d'encre : 4 blocs").formatted(Formatting.DARK_PURPLE));
        tooltip.add(Text.literal("Cécité 4 s + Lenteur II 6 s · aucun dégât")
                .formatted(Formatting.GRAY));
    }
}
