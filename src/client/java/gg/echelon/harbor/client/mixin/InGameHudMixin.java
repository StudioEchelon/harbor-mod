package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.HarborHud;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.option.AttackIndicator;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * HUD HARBOR : la hotbar, les cœurs/armure/faim/air et la barre d'XP vanilla
 * (textures pixel 16×16) sont remplacés par le rendu vectoriel du mod.
 * Positions vanilla conservées au pixel près — la jauge de soif SDF existante
 * (HarborClient) reste alignée et les habitudes de lecture aussi.
 */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {

    @Shadow @org.spongepowered.asm.mixin.Final private MinecraftClient client;

    @Shadow public abstract int getTicks();

    @Unique
    private PlayerEntity harbor$player() {
        return ((InGameHudAccessor) this).harbor$cameraPlayer();
    }

    // ── HOTBAR ────────────────────────────────────────────────────────────
    @Inject(method = "renderHotbar", at = @At("HEAD"), cancellable = true)
    private void harbor$hotbar(DrawContext ctx, RenderTickCounter counter, CallbackInfo ci) {
        PlayerEntity player = harbor$player();
        if (player == null) return;
        ci.cancel();

        ItemStack offhand = player.getOffHandStack();
        boolean offhandLeft = player.getMainArm().getOpposite() == Arm.LEFT;
        int i = ctx.getScaledWindowWidth() / 2;
        int sh = ctx.getScaledWindowHeight();
        int selected = player.getInventory().selectedSlot;

        // 1) TOUTES les formes SDF d'abord (jamais entrelacé avec les items)
        HarborHud.hotbarFrame(ctx, selected, offhandLeft, !offhand.isEmpty());

        AttackIndicator mode = this.client.options.getAttackIndicator().getValue();
        float cd = player.getAttackCooldownProgress(0f);
        if (mode == AttackIndicator.HOTBAR && cd < 1f) {
            HarborHud.attackIndicator(ctx, offhandLeft ? i + 97 : i - 115, sh - 27, cd);
        }

        // 2) puis les items
        InGameHudAccessor acc = (InGameHudAccessor) this;
        int seed = 1;
        int iy = sh - 16 - 3;
        for (int m = 0; m < 9; m++) {
            acc.harbor$hotbarItem(ctx, i - 90 + m * 20, iy, counter, player,
                    player.getInventory().main.get(m), seed++);
        }
        if (!offhand.isEmpty()) {
            acc.harbor$hotbarItem(ctx, offhandLeft ? i - 117 : i + 101, iy,
                    counter, player, offhand, seed);
        }
    }

    // ── CŒURS / ARMURE / FAIM / AIR ───────────────────────────────────────
    @Inject(method = "renderStatusBars", at = @At("HEAD"), cancellable = true)
    private void harbor$statusBars(DrawContext ctx, CallbackInfo ci) {
        PlayerEntity player = harbor$player();
        if (player == null) return;
        ci.cancel();
        HarborHud.statusBars(ctx, player, getTicks());
    }

    // ── BARRE D'XP ────────────────────────────────────────────────────────
    @Inject(method = "renderExperienceBar", at = @At("HEAD"), cancellable = true)
    private void harbor$xpBar(DrawContext ctx, int x, CallbackInfo ci) {
        PlayerEntity player = harbor$player();
        if (player == null) return;
        ci.cancel();
        HarborHud.experienceBar(ctx, player, x);
    }

    @Inject(method = "renderExperienceLevel", at = @At("HEAD"), cancellable = true)
    private void harbor$xpLevel(DrawContext ctx, RenderTickCounter counter, CallbackInfo ci) {
        PlayerEntity player = harbor$player();
        if (player == null || this.client.interactionManager == null
                || !this.client.interactionManager.hasExperienceBar()) return;
        ci.cancel();
        HarborHud.experienceLevel(ctx, player);
    }
}
