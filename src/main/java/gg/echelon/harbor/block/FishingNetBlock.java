package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * FILET DE PÊCHE : pose-le au ras de l'eau (eau dessous obligatoire) — il
 * pêche TOUT SEUL. Clic droit → interface : les 4 prises et la jauge de filet.
 */
public class FishingNetBlock extends BlockWithEntity {

    public static final MapCodec<FishingNetBlock> CODEC = createCodec(FishingNetBlock::new);
    private static final VoxelShape SHAPE = createCuboidShape(0, 0, 0, 16, 1.5, 16);

    public FishingNetBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new FishingNetBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == gg.echelon.harbor.HarborBlocks.FISHING_NET_BE
                ? (w, p, s, be) -> FishingNetBlockEntity.tick(w, p, s, (FishingNetBlockEntity) be)
                : null;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        // façon Raft : main vide → on relève le filet d'un geste
        if (player.getMainHandStack().isEmpty() && !player.isSneaking()
                && world.getBlockEntity(pos) instanceof FishingNetBlockEntity be
                && HarborMachines.takeOutput(be, player)) {
            be.sync();   // le rendu des poissons dans le filet doit se vider
            world.playSound(null, pos, net.minecraft.sound.SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                    net.minecraft.sound.SoundCategory.BLOCKS, 0.9f, 1.0f);
            return ActionResult.SUCCESS;
        }
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
