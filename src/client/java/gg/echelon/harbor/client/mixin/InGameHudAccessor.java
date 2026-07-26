package gg.echelon.harbor.client.mixin;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** accès aux routines privées d'InGameHud pour le HUD Harbor. */
@Mixin(InGameHud.class)
public interface InGameHudAccessor {

    @Invoker("getCameraPlayer")
    PlayerEntity harbor$cameraPlayer();

    @Invoker("renderHotbarItem")
    void harbor$hotbarItem(DrawContext ctx, int x, int y, RenderTickCounter counter,
                           PlayerEntity player, ItemStack stack, int seed);
}
