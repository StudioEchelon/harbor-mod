package gg.echelon.harbor.item;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * PLAN — parchemin de recherche (Phase 5). Se trouve/s'échange, puis se redéploie
 * (clic droit) en POINTS DE RECHERCHE ({@link gg.echelon.harbor.game.Research}).
 * C'est le pont « loot → PR » : donjons/épaves/world-events peuvent en lâcher.
 */
public class PlanItem extends Item {

    public PlanItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (!world.isClient && user instanceof ServerPlayerEntity player) {
            gg.echelon.harbor.game.Research.redeemPlan(player);
            if (!player.getAbilities().creativeMode) stack.decrement(1);
        }
        return TypedActionResult.success(stack, world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.translatable("item.harbor.plan.hint").setStyle(net.minecraft.text.Style.EMPTY
                .withColor(0x8FD8FF)));
    }
}
