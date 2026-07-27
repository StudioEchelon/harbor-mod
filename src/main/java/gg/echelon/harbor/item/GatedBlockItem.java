package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.Block;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.util.ActionResult;

/**
 * BLOCKITEM VERROUILLÉ PAR MÉTIER — même double verrou que {@link JobGatedItem}
 * (craft via {@code SlotJobGateMixin} + revérification à la POSE).
 */
public class GatedBlockItem extends BlockItem implements JobGatedItem {

    private final Jobs.Job job;
    private final int level;

    public GatedBlockItem(Block block, Settings settings, Jobs.Job job, int level) {
        super(block, settings);
        this.job = job;
        this.level = level;
    }

    @Override public Jobs.Job job() { return job; }
    @Override public int reqLevel() { return level; }

    @Override
    public ActionResult place(ItemPlacementContext context) {
        if (context.getPlayer() != null && !JobGatedItem.check(context.getPlayer(), this)) {
            return ActionResult.FAIL;
        }
        return super.place(context);
    }
}
