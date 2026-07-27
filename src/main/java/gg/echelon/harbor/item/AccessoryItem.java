package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Accessories;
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
 * Un ACCESSOIRE (type Baubles/Curios) : un item qui ne s'équipe PAS dans
 * l'inventaire vanilla mais dans l'un des 5 emplacements serveur gérés par
 * {@link Accessories} (amulette / gants / anneau / ceinture / cape).
 *
 * <p>L'item lui-même est inerte : il ne porte AUCUN
 * {@code AttributeModifiersComponent} (il n'est jamais dans un slot
 * d'équipement vanilla, ça ne s'appliquerait pas). Tout l'effet est appliqué au
 * JOUEUR par {@link Accessories}, tant que l'accessoire est équipé.</p>
 *
 * <p>Clic droit = raccourci d'équipement (l'écran {@code /accessoires} reste la
 * voie principale).</p>
 */
public class AccessoryItem extends Item {

    public final Accessories.Effect effect;

    public AccessoryItem(Accessories.Effect effect, Settings settings) {
        super(settings);
        this.effect = effect;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        if (!world.isClient && user instanceof ServerPlayerEntity pl) {
            Accessories.equipFromHand(pl, hand);
        }
        return TypedActionResult.success(user.getStackInHand(hand), world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§8Emplacement : §b" + effect.slot.label));
        tooltip.add(Text.literal("§f" + effect.describe()));
        tooltip.add(Text.literal("§8Clic droit ou §7/accessoires §8pour équiper"));
    }
}
