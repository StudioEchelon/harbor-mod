package gg.echelon.harbor.item;

import gg.echelon.harbor.game.RaftSiege;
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
 * CLOCHE D'ALARME — le déclencheur volontaire de l'{@link RaftSiege assaut du
 * raft}. Clic droit : la cloche sonne, l'assaut démarre après le télégraphe, et
 * la cloche est consommée (sauf en créatif).
 *
 * <p>Elle n'est PAS consommée quand l'assaut est refusé (assaut déjà en cours,
 * lune de sang levée, joueur pas en mer) : {@link RaftSiege#tryStart} envoie
 * alors son propre message d'explication et rend la main.</p>
 */
public class AlarmBellItem extends Item {

    public AlarmBellItem(Settings settings) {
        super(settings);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient || !(user instanceof ServerPlayerEntity pl)) {
            return TypedActionResult.success(stack, world.isClient);
        }
        if (!RaftSiege.tryStart(pl, "cloche")) return TypedActionResult.fail(stack);
        if (!pl.isCreative()) stack.decrement(1);
        return TypedActionResult.consume(stack);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Clic droit §8— §7sonne l'assaut du raft."));
        tooltip.add(Text.literal("§c" + RaftSiege.WAVES + " vagues §7d'assaillants, prime croissante."));
        tooltip.add(Text.literal("§8Sans effet pendant une lune de sang."));
    }
}
