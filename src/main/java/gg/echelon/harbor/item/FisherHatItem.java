package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * CHAPEAU DE PÊCHEUR — item PÊCHEUR niveau 40. Porté (casque) :
 * <ul>
 *   <li>+8 % de « prise bonus » (s'ajoute au bonus passif du métier) ;</li>
 *   <li>+2 % de chance de trophée ;</li>
 *   <li>20 % de chances qu'un appât ne soit PAS consommé à la prise.</li>
 * </ul>
 * Les bonus sont lus par {@code Fishing.hatWorn} — et exigent le niveau 40,
 * donc le prêter à un moussaillon ne donne rien.
 */
public class FisherHatItem extends ArmorItem implements JobGatedItem {

    public FisherHatItem(RegistryEntry<ArmorMaterial> material, Settings settings) {
        super(material, Type.HELMET, settings);
    }

    @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }
    @Override public int reqLevel() { return 40; }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        if (!world.isClient && !JobGatedItem.check(user, this)) {
            return TypedActionResult.fail(user.getStackInHand(hand));
        }
        return super.use(world, user, hand);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("+8 % prise bonus · +2 % trophée").formatted(Formatting.AQUA));
        tooltip.add(Text.literal("20 % d'appâts économisés").formatted(Formatting.AQUA));
    }
}
