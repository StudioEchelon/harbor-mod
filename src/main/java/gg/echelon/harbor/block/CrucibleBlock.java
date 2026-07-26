package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.IntProperty;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * CREUSET : pierre (cobble + chaleur dessous → 1 seau de lave) ou bois
 * (feuilles/pousses → 1 seau d'eau). LEVEL 0-4 = fluide qui monte.
 * Clic droit → interface (matière, seau vide, sortie, jauge de fluide).
 */
public class CrucibleBlock extends BlockWithEntity {

    public static final MapCodec<CrucibleBlock> CODEC = createCodec(s -> new CrucibleBlock(s, false));
    public static final IntProperty LEVEL = IntProperty.of("level", 0, 4);
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 12, 15);

    public final boolean wood;

    public CrucibleBlock(Settings settings, boolean wood) {
        super(settings);
        this.wood = wood;
        setDefaultState(getDefaultState().with(LEVEL, 0));
    }

    private CrucibleBlock(Settings settings) { this(settings, false); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected void appendProperties(StateManager.Builder<net.minecraft.block.Block, BlockState> builder) {
        builder.add(LEVEL);
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new CrucibleBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == HarborExNihilo.CRUCIBLE_BE && !world.isClient
                ? (w, p, s, be) -> CrucibleBlockEntity.tick(w, p, s, (CrucibleBlockEntity) be)
                : null;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
