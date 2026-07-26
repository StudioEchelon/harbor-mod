package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.tooltip.TooltipActions;
import net.minecraft.item.tooltip.TooltipData;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Fiches d'action Harbor via le pipeline vanilla : si un item a une fiche
 * ({@link TooltipActions}) et n'a pas déjà un TooltipData (bundle…), on
 * attache le nôtre — TooltipComponentCallback (HarborClient) le transforme
 * ensuite en {@code ActionTooltipComponent}. Zéro modification des items.
 */
@Mixin(ItemStack.class)
public class ItemStackTooltipDataMixin {

    @Inject(method = "getTooltipData", at = @At("RETURN"), cancellable = true)
    private void harbor$ficheData(CallbackInfoReturnable<Optional<TooltipData>> cir) {
        if (cir.getReturnValue().isPresent()) return;
        ItemStack self = (ItemStack) (Object) this;
        TooltipActions.Fiche fiche = TooltipActions.get(self.getItem());
        if (fiche != null) cir.setReturnValue(Optional.of(new TooltipActions.FicheData(fiche)));
    }
}
