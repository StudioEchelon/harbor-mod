package gg.echelon.harbor.game;

import gg.echelon.harbor.HarborFoods;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;

/**
 * D'OÙ VIENNENT LES NOIX : les palmes des palmiers (feuilles de jungle, ce que
 * pose la génération d'îles) en lâchent parfois une entière quand on les casse
 * — comme les pommes des chênes en vanilla. Zéro scan par tick, on ne réagit
 * qu'à la casse d'un bloc.
 */
public final class Coconuts {

    /** chance de base d'une noix par bloc de palme cassé. */
    private static final float CHANCE = 0.06f;

    private Coconuts() {}

    public static void init() {
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (world.isClient || !(world instanceof ServerWorld sw)) return;
            if (!state.isOf(Blocks.JUNGLE_LEAVES)) return;
            if (player.isCreative()) return;
            // la cisaille récolte la feuille, pas le fruit
            if (player.getMainHandStack().isOf(Items.SHEARS)) return;
            if (sw.random.nextFloat() >= CHANCE) return;

            net.minecraft.entity.ItemEntity drop = new net.minecraft.entity.ItemEntity(sw,
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    new ItemStack(HarborFoods.WHOLE_COCONUT, 1));
            drop.setVelocity(Vec3d.ZERO);
            drop.setToDefaultPickupDelay();
            sw.spawnEntity(drop);
        });
    }
}
