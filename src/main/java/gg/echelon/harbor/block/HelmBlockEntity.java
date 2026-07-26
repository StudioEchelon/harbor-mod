package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.util.math.BlockPos;

/** BE minimal : support du renderer mesh du gouvernail. */
public class HelmBlockEntity extends BlockEntity {

    public HelmBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.HELM_BE, pos, state);
    }
}
