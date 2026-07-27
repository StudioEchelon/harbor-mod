package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * HACHE D'ABATTAGE — hache du BÛCHERON (niveau 15). Abat l'arbre entier
 * (flood-fill borné) ; la propagation vit dans
 * {@link gg.echelon.harbor.game.JobTools}. Sneak = coupe normale, 1 bûche.
 */
public class FellingAxeItem extends AxeItem implements JobGatedItem {

    public FellingAxeItem(ToolMaterial material, Settings settings) {
        super(material, settings);
    }

    @Override public Jobs.Job job() { return Jobs.Job.BUCHERON; }

    @Override
    public boolean canMine(BlockState state, World world, BlockPos pos, PlayerEntity miner) {
        return JobGatedItem.check(miner, this) && super.canMine(state, world, pos, miner);
    }
}
