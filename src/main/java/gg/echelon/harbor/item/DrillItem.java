package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.PickaxeItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * FOREUSE — pioche du MINEUR (niveau 15). Casse en 3×3 dans le plan
 * perpendiculaire au regard ; le motif lui-même vit dans
 * {@link gg.echelon.harbor.game.JobTools}. Sneak = casse normale, 1 bloc.
 */
public class DrillItem extends PickaxeItem implements JobGatedItem {

    public DrillItem(ToolMaterial material, Settings settings) {
        super(material, settings);
    }

    @Override public Jobs.Job job() { return Jobs.Job.MINEUR; }

    /** filet de sécurité : sans le niveau, la foreuse ne mine rien. */
    @Override
    public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
        return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
    }
}
