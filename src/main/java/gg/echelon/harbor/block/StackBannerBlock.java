package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.item.ItemPlacementContext;

/**
 * BANNIÈRE DE STACK — plantée au sol, elle rassemble les mobs des environs en
 * piles ({@link gg.echelon.harbor.game.StackMobs}). Toute la mécanique est dans
 * {@link StackBannerBlockEntity} ; ce bloc n'est que la coque : orientation à la
 * pose, boîte de collision de mât, et un clic droit qui rend compte du travail
 * fait (rayon, plafond, total absorbé).
 */
public class StackBannerBlock extends BlockWithEntity {

    public static final MapCodec<StackBannerBlock> CODEC = createCodec(StackBannerBlock::new);

    public static final DirectionProperty FACING = net.minecraft.state.property.Properties.HORIZONTAL_FACING;

    /** mât central : on ne bloque pas tout le cube, une bannière n'est pas un mur. */
    private static final VoxelShape SHAPE = VoxelShapes.cuboid(0.375, 0.0, 0.375, 0.625, 1.0, 0.625);

    public StackBannerBlock(Settings settings) {
        super(settings);
        setDefaultState(getStateManager().getDefaultState().with(FACING, Direction.NORTH));
    }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected void appendProperties(StateManager.Builder<net.minecraft.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        return getDefaultState().with(FACING, ctx.getHorizontalPlayerFacing().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, BlockRotation rotation) {
        return state.with(FACING, rotation.rotate(state.get(FACING)));
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new StackBannerBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborBlocks.STACK_BANNER_BE) return null;
        return (w, p, s, be) -> ((StackBannerBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof StackBannerBlockEntity be)) return ActionResult.PASS;
        player.sendMessage(Text.literal("§6⚑ Bannière de stack §7— rayon §f"
                + (int) StackBannerBlockEntity.RADIUS + "§7 blocs, pile max §f"
                + StackBannerBlockEntity.CAP + "§7, §f" + be.merged() + "§7 mobs empilés."), true);
        return ActionResult.SUCCESS;
    }
}
