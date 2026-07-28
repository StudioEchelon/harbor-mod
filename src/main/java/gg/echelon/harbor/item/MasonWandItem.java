package gg.echelon.harbor.item;

import gg.echelon.harbor.game.MasonWand;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * BAGUETTE DU CHARPENTIER — l'item ; toute la logique vit dans
 * {@link MasonWand} (partagée avec l'aperçu client).
 *
 * <ul>
 *   <li>Clic DROIT sur un bloc : VALIDE l'aperçu (pose / retire).</li>
 *   <li>⇧ + clic DROIT : change de mode (l'aperçu suit immédiatement).</li>
 *   <li>Clic GAUCHE sur un bloc : change la taille (sans casser le bloc).</li>
 *   <li>⇧ + molette : mode ; ⇧ + molette + sprint : taille.</li>
 * </ul>
 */
public class MasonWandItem extends Item {

    public MasonWandItem(Settings settings) { super(settings); }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        PlayerEntity user = ctx.getPlayer();
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) return ActionResult.SUCCESS;
        if (pl.isSneaking()) {
            MasonWand.cycleMode(pl, 1);
            return ActionResult.SUCCESS;
        }
        MasonWand.apply(pl, ctx.getStack(), ctx.getBlockPos(), ctx.getSide());
        return ActionResult.SUCCESS;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) return TypedActionResult.success(stack);
        // clic droit dans le vide + accroupi : change quand même de mode
        if (pl.isSneaking()) MasonWand.cycleMode(pl, 1);
        return TypedActionResult.success(stack);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.translatable("harbor.wand.tip.mode",
                Text.translatable(MasonWand.modeKey(MasonWand.mode(stack))),
                MasonWand.size(stack)).formatted(Formatting.AQUA));
        tooltip.add(Text.translatable("harbor.wand.tip.use").formatted(Formatting.GRAY));
        tooltip.add(Text.translatable("harbor.wand.tip.keys").formatted(Formatting.DARK_GRAY));
        tooltip.add(Text.translatable("harbor.wand.tip.cap", MasonWand.MAX_BLOCKS).formatted(Formatting.DARK_GRAY));
    }
}
