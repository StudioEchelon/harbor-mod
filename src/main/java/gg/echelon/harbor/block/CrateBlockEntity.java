package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.util.math.BlockPos;

/** État transitoire de la crate : verrou anti double-ouverture. */
public class CrateBlockEntity extends BlockEntity {

    private long busyUntil = 0;   // temps monde ; pas besoin de persister

    public CrateBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.CRATE_BE, pos, state);
    }

    public boolean isBusy(long worldTime) { return worldTime < busyUntil; }

    public void setBusy(long until) { this.busyUntil = until; }
}
