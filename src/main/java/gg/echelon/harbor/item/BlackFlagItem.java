package gg.echelon.harbor.item;

import gg.echelon.harbor.game.PirateRaid;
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
 * PAVILLON NOIR — le déclencheur volontaire du {@link PirateRaid raid pirate}.
 * Clic droit : un navire mouille dans la brume, 15 hommes en descendent, leur
 * capitaine ferme la marche — et le pavillon est consommé (sauf en créatif).
 *
 * <p>Il n'est PAS consommé quand le raid est refusé (raid déjà en cours, assaut
 * du raft, lune de sang, pas en mer, pas d'eau libre pour mouiller) :
 * {@link PirateRaid#tryStart} envoie alors son propre message et rend la main.</p>
 */
public class BlackFlagItem extends Item {

    public BlackFlagItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) {
            return TypedActionResult.success(stack, world.isClient);
        }
        if (!PirateRaid.tryStart(pl, "pavillon")) return TypedActionResult.fail(stack);
        if (!pl.isCreative()) stack.decrement(1);
        return TypedActionResult.consume(stack);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Clic droit §8— §7hisse le pavillon et appelle un navire."));
        tooltip.add(Text.literal("§c" + PirateRaid.ASSAILANTS + " assaillants §7puis un §5capitaine§7."));
        tooltip.add(Text.literal("§8Le navire disparaît à la fin du raid."));
        tooltip.add(Text.literal("§8Sans effet pendant un assaut ou une lune de sang."));
    }
}
