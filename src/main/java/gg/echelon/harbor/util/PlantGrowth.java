package gg.echelon.harbor.util;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.CocoaBlock;
import net.minecraft.block.CropBlock;
import net.minecraft.block.Fertilizable;
import net.minecraft.block.NetherWartBlock;
import net.minecraft.block.SaplingBlock;
import net.minecraft.block.StemBlock;
import net.minecraft.block.SugarCaneBlock;
import net.minecraft.block.SweetBerryBushBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

/**
 * Petit socle commun du chantier AGRICULTURE (arrosoir + totem de croissance) :
 * « qu'est-ce qu'une plante qu'on a le droit de pousser » et « comment la
 * pousser d'un cran ».
 *
 * <p>La liste blanche est VOLONTAIREMENT restrictive : {@link Fertilizable}
 * inclut aussi l'herbe, les feuilles ou le mycélium, dont la « croissance »
 * vanilla consiste à cracher des fleurs / des blocs autour. Ici on ne touche
 * qu'à ce qu'un joueur a semé.</p>
 */
public final class PlantGrowth {

    private PlantGrowth() {}

    /** cette plante fait-elle partie de ce qu'un arrosoir/totem a le droit de pousser ? */
    public static boolean isCrop(BlockState state) {
        Block b = state.getBlock();
        return b instanceof CropBlock
                || b instanceof StemBlock
                || b instanceof SweetBerryBushBlock
                || b instanceof CocoaBlock
                || b instanceof SaplingBlock
                || b instanceof SugarCaneBlock
                || b instanceof NetherWartBlock;
    }

    /**
     * Avance la plante d'un cran. Deux voies :
     * <ol>
     *   <li>{@link Fertilizable} (cultures, pousses, cacao…) → même code que
     *       la poudre d'os, mais SANS consommer d'os ;</li>
     *   <li>sinon, un {@code randomTick} supplémentaire (canne à sucre, verrue)
     *       — exactement ce que ferait la chance naturelle, en plus tôt.</li>
     * </ol>
     *
     * @return true si un cran a effectivement été appliqué
     */
    public static boolean push(ServerWorld world, BlockPos pos, BlockState state) {
        if (!isCrop(state)) return false;

        if (state.getBlock() instanceof Fertilizable f
                && f.isFertilizable(world, pos, state)
                && f.canGrow(world, world.random, pos, state)) {
            f.grow(world, world.random, pos, state);
            return true;
        }
        if (state.hasRandomTicks()) {
            state.randomTick(world, pos, world.random);
            return true;
        }
        return false;
    }

    /** une culture MÛRE (au sens CropBlock) — cible des corbeaux. */
    public static boolean isRipeCrop(BlockState state) {
        return state.getBlock() instanceof CropBlock crop && crop.isMature(state);
    }
}
