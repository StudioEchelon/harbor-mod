package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** PLATEFORME OFFSHORE : le tycoon du large — pompe des ressources du fond
 *  marin, s'améliore niveau par niveau. Clic droit = console de gestion. */
public class OffshoreRigBlock extends BlockWithEntity {

    public static final MapCodec<OffshoreRigBlock> CODEC = createCodec(OffshoreRigBlock::new);

    public OffshoreRigBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new OffshoreRigBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborBlocks.OFFSHORE_RIG_BE) return null;
        // tick gaté : ~2 s (%40) — la production est calculée par delta de temps, pas par tick
        return (w, p, s, be) -> { if ((w.getTime() % 40L) == 0L) ((OffshoreRigBlockEntity) be).tickServer(); };
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (!world.isClient && player instanceof ServerPlayerEntity spl
                && world.getBlockEntity(pos) instanceof OffshoreRigBlockEntity be) {
            be.openFor(spl);
        }
        return ActionResult.SUCCESS;
    }
}
