package gg.echelon.harbor.mixin;

import gg.echelon.harbor.item.JobGatedItem;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.slot.CraftingResultSlot;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * VERROU DE CRAFT DES OUTILS DE MÉTIER.
 *
 * <p>{@code CraftingResultSlot} n'a pas de {@code canTakeItems} propre : on
 * cible {@link Slot} et on filtre sur le type. Les trois façons de sortir un
 * résultat de la grille ({@code PICKUP}, {@code QUICK_MOVE}, {@code THROW})
 * passent toutes par {@code canTakeItems} dans
 * {@code ScreenHandler.internalOnSlotClick} — c'est donc le point d'étranglement
 * unique, aussi bien pour la grille 2×2 de l'inventaire que pour l'établi.</p>
 *
 * <p>Uniquement côté serveur (voir {@link JobGatedItem#allowed}) : le client
 * n'a pas la table d'XP des métiers.</p>
 */
@Mixin(Slot.class)
public abstract class SlotJobGateMixin {

    @Inject(method = "canTakeItems", at = @At("HEAD"), cancellable = true)
    private void harbor$jobGate(PlayerEntity player, CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof CraftingResultSlot)) return;
        ItemStack result = ((Slot) (Object) this).getStack();
        if (result.isEmpty() || !(result.getItem() instanceof JobGatedItem)) return;
        if (!JobGatedItem.allowed(player, result.getItem())) {
            JobGatedItem.warn(player, result.getItem());
            cir.setReturnValue(false);
        }
    }
}
