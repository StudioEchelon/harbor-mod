package gg.echelon.harbor.item;

import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.HarborFoods;
import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/**
 * COUTEAU À FILETER — item PÊCHEUR niveau 25. Couteau en main, poisson CRU en
 * main SECONDAIRE : clic droit → le poisson est levé en <b>2 filets</b>
 * (nourriture propre, se cuit ou se mange telle quelle), avec <b>6 % de chance
 * de trouver une nacre</b> dans les entrailles. +2 XP pêcheur par poisson.
 * Le débouché : transformer la pêche de masse en garde-manger + nacres.
 */
public class FilletKnifeItem extends Item implements JobGatedItem {

    public FilletKnifeItem(Settings settings) { super(settings); }

    @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }
    @Override public int reqLevel() { return 25; }

    /** poissons filetables (crus uniquement). */
    public static boolean filletable(ItemStack s) {
        return s.isOf(Items.COD) || s.isOf(Items.SALMON) || s.isOf(Items.TROPICAL_FISH)
                || s.isOf(HarborFoods.RAW_LANTERNFISH) || s.isOf(HarborFoods.RAW_ANGLERFISH);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack knife = user.getStackInHand(hand);
        if (hand != Hand.MAIN_HAND) return TypedActionResult.pass(knife);
        ItemStack fish = user.getOffHandStack();
        if (!filletable(fish)) {
            if (!world.isClient && user instanceof ServerPlayerEntity spl) {
                spl.sendMessage(Text.literal("Prends un poisson cru en main secondaire")
                        .styled(s -> s.withColor(0x9AB8D0)), true);
            }
            return TypedActionResult.fail(knife);
        }
        if (world.isClient) return TypedActionResult.success(knife);
        if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(knife);
        if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(knife);
        if (!(user instanceof ServerPlayerEntity pl)) return TypedActionResult.pass(knife);

        fish.decrement(1);
        give(pl, new ItemStack(HarborFisher.FISH_FILLET, 2));
        if (pl.getRandom().nextFloat() < 0.06f) {
            give(pl, new ItemStack(HarborFisher.NACRE));
            pl.sendMessage(Text.literal("✨ Une nacre dans les entrailles !")
                    .styled(s -> s.withColor(0xF2B33D)), true);
        }
        Jobs.addFisherXp(pl, 2);
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_SLIME_ATTACK,
                SoundCategory.PLAYERS, 0.6f, 1.5f);
        knife.damage(1, pl, EquipmentSlot.MAINHAND);
        pl.getItemCooldownManager().set(this, 8);
        return TypedActionResult.success(knife);
    }

    private static void give(ServerPlayerEntity pl, ItemStack s) {
        if (!pl.giveItemStack(s)) pl.dropItem(s, false);
    }
}
