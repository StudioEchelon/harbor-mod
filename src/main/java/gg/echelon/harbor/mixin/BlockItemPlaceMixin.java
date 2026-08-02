package gg.echelon.harbor.mixin;

import gg.echelon.harbor.game.BlockGuide;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Seul point du jeu qui voit À LA FOIS le poseur, le bloc posé et la RÉUSSITE
 * de la pose : on y branche le tooltip one-shot de {@link BlockGuide}.
 *
 * <p>Volontairement muet côté client et pour tout ce qui n'est pas un joueur
 * serveur (dispenser, faux joueur). Aucune allocation quand le bloc n'est pas
 * au registre : {@code BlockGuide.onPlaced} sort sur un simple lookup.</p>
 */
@Mixin(BlockItem.class)
public class BlockItemPlaceMixin {

    @Inject(method = "place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;",
            at = @At("RETURN"))
    private void harbor$afterPlace(ItemPlacementContext context,
                                   CallbackInfoReturnable<ActionResult> cir) {
        if (!cir.getReturnValue().isAccepted()) return;
        if (context.getWorld().isClient) return;
        if (!(context.getPlayer() instanceof ServerPlayerEntity pl)) return;
        BlockGuide.onPlaced(pl, context.getWorld(), context.getBlockPos(),
                ((BlockItem) (Object) this).getBlock());
    }
}
