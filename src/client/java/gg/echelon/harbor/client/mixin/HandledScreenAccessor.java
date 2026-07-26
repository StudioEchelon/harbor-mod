package gg.echelon.harbor.client.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** accès aux coordonnées du panneau (protected dans HandledScreen). */
@Mixin(HandledScreen.class)
public interface HandledScreenAccessor {
    @Accessor("x") int harbor$x();
    @Accessor("y") int harbor$y();
}
