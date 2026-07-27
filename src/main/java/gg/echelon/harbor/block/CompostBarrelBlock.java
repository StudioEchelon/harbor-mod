package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ComposterBlock;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.IntProperty;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * BARIL DE COMPOST : clic droit → interface. On dépose de la matière végétale
 * dans le slot d'entrée, la jauge monte (LEVEL 0-4), ça mûrit, et la terre
 * arrive dans le slot de sortie (LEVEL 5 pendant la maturation finale).
 */
public class CompostBarrelBlock extends BlockWithEntity {

    public static final MapCodec<CompostBarrelBlock> CODEC = createCodec(CompostBarrelBlock::new);
    public static final IntProperty LEVEL = IntProperty.of("level", 0, 5);
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 14, 15);

    public CompostBarrelBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(LEVEL, 0));
    }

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
        return new CompostBarrelBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == HarborExNihilo.COMPOST_BARREL_BE && !world.isClient
                ? (w, p, s, be) -> CompostBarrelBlockEntity.tick(w, p, s, (CompostBarrelBlockEntity) be)
                : null;
    }

    /** compostable = table vanilla du composteur (feuilles, graines, nourriture végétale…). */
    public static boolean compostable(ItemStack stack) {
        return !stack.isEmpty() && ComposterBlock.ITEM_TO_LEVEL_INCREASE_CHANCE.containsKey(stack.getItem());
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (world.getBlockEntity(pos) instanceof CompostBarrelBlockEntity be) {
            ItemStack hand = player.getMainHandStack();
            // façon Raft : les épluchures en main → droit dans le baril
            if (compostable(hand) && HarborMachines.feedSlot(be, 0, hand)) {
                world.playSound(null, pos, net.minecraft.sound.SoundEvents.BLOCK_COMPOSTER_FILL,
                        net.minecraft.sound.SoundCategory.BLOCKS, 0.9f, 1.0f);
                return ActionResult.SUCCESS;
            }
            // main vide → on ramasse la terre prête
            if (hand.isEmpty() && !player.isSneaking() && HarborMachines.takeOutput(be, player)) {
                world.playSound(null, pos, net.minecraft.sound.SoundEvents.BLOCK_ROOTED_DIRT_BREAK,
                        net.minecraft.sound.SoundCategory.BLOCKS, 0.8f, 1.0f);
                return ActionResult.SUCCESS;
            }
        }
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
