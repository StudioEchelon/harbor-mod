package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.item.CanteenItem;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.TypedActionResult;

/**
 * PUISER À LA MER — l'entrée du circuit de soif, rendue triviale : une
 * bouteille en verre + un clic droit sur l'eau = une fiole d'EAU SALÉE
 * clairement nommée.
 *
 * <p>On intercepte au niveau de {@link UseItemCallback} et pas d'un
 * {@code UseBlockCallback} : le raycast d'interaction vanilla ignore les
 * fluides, donc viser la mer ne produit jamais de « clic sur bloc ». On refait
 * donc le lancer de rayon nous-mêmes (fluides inclus) et on ANNULE le
 * remplissage vanilla — sinon le joueur repartirait avec une potion d'eau
 * potable, ce qui court-circuiterait tout le purificateur.</p>
 *
 * <p>Harbor est un monde 100 % océan : toute source d'eau est saumâtre. Pas de
 * cas particulier « eau douce naturelle » — l'eau douce se fabrique
 * (purificateur) ou tombe du ciel (récupérateur de pluie).</p>
 */
public final class SeaWater {

    private SeaWater() {}

    public static void init() {
        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!stack.isOf(Items.GLASS_BOTTLE)) return TypedActionResult.pass(stack);
            if (world.isClient || !(player instanceof ServerPlayerEntity pl)) {
                return TypedActionResult.pass(stack);
            }
            if (!CanteenItem.lookingAtWater(pl)) return TypedActionResult.pass(stack);

            if (!pl.isCreative()) stack.decrement(1);
            ItemStack filled = new ItemStack(HarborNewItems.SALT_WATER_BOTTLE);
            if (!pl.getInventory().insertStack(filled)) pl.dropItem(filled, false);

            world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BOTTLE_FILL,
                    SoundCategory.PLAYERS, 0.9f, 0.75f);
            pl.sendMessage(Text.literal("§2🌊 §fFiole d'§2eau salée §7puisée §8— "
                    + "imbuvable telle quelle, passe-la au purificateur."), true);
            // SUCCESS = on consomme l'interaction : le remplissage vanilla est annulé
            return TypedActionResult.success(stack);
        });
    }
}
