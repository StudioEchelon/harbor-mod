package gg.echelon.harbor.item;

import gg.echelon.harbor.network.HubOpenPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * BOUSSOLE HUB : item verrouillé dans le slot 9 de la hotbar (index 8).
 * Clic droit → le serveur envoie {@link HubOpenPayload} au joueur, qui ouvre
 * l'écran hub côté client (grille de raccourcis vers les grandes commandes).
 */
public class CompassHubItem extends Item {

    public CompassHubItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (!world.isClient && user instanceof ServerPlayerEntity player) {
            // ~0 = tous les raccourcis débloqués (logique de rang à brancher plus tard)
            ServerPlayNetworking.send(player, new HubOpenPayload(~0));
            world.playSound(null, user.getBlockPos(), SoundEvents.UI_BUTTON_CLICK.value(),
                    SoundCategory.PLAYERS, 0.4f, 1.6f);
        }
        return TypedActionResult.success(stack, world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§bClic droit §7pour ouvrir le hub."));
        tooltip.add(Text.literal("§8Accès rapide à toutes les destinations."));
    }
}
