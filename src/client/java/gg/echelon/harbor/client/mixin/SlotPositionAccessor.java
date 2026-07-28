package gg.echelon.harbor.client.mixin;

import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code Slot.x} / {@code Slot.y} sont {@code final} en vanilla : le seul moyen
 * de déplacer un slot sans recréer le handler est de lever le final.
 *
 * <p>C'est CE point qui garantit que le dessin ET la zone de clic bougent
 * ensemble : {@code HandledScreen.drawSlot} et {@code isPointOverSlot} lisent
 * tous les deux ces deux champs. Repositionner le slot lui-même (au lieu de
 * décaler seulement le rendu) rend la désynchronisation impossible.
 *
 * <p>Uniquement des setters : rien dans le mod n'appelle ceci en dehors de
 * {@link CreativeScreenMixin}.
 */
@Mixin(Slot.class)
public interface SlotPositionAccessor {
    @Mutable @Accessor("x") void harbor$setX(int x);
    @Mutable @Accessor("y") void harbor$setY(int y);
}
