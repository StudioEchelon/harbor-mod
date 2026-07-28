package gg.echelon.harbor.client.mixin;

import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code Slot.x} / {@code Slot.y} sont {@code public final} : impossible de
 * réimplanter les cases de l'inventaire survie sans les rendre mutables.
 *
 * <p><b>Pourquoi déplacer le vrai {@link Slot} plutôt que redessiner ailleurs :</b>
 * {@code HandledScreen} utilise EXACTEMENT ces deux champs pour les trois
 * choses qui doivent rester solidaires — le dessin ({@code drawSlot}), le
 * survol et le clic ({@code isPointOverSlot → isPointWithinBounds(slot.x,
 * slot.y, 16, 16, …)}). Bouger le champ bouge donc les trois d'un bloc ; toute
 * autre approche (dessiner à un endroit, laisser la zone de clic à l'autre)
 * rend l'écran injouable.</p>
 *
 * <p>Strictement CLIENT : le serveur possède ses propres instances de
 * {@code Slot} dans son propre {@code PlayerScreenHandler}. Aucune coordonnée
 * ne circule sur le réseau (les clics voyagent en <i>index</i> de slot), donc
 * ce déplacement ne peut pas désynchroniser un inventaire.</p>
 */
@Mixin(Slot.class)
public interface SlotPosAccessor {

    @Mutable @Accessor("x") void harbor$setX(int x);

    @Mutable @Accessor("y") void harbor$setY(int y);
}
