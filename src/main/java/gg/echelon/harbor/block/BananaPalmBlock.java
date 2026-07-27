package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.PlantBlock;
import net.minecraft.block.ShapeContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.IntProperty;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.world.WorldView;

/**
 * BANANIER : se plante sur n'importe quel bloc plein (radeau compris), pousse
 * en 3 stades, clic droit à maturité = régime de bananes (+ parfois un rejet à
 * replanter). Cassé mûr : des bûches en bonus — l'arbre du raft.
 */
public class BananaPalmBlock extends PlantBlock {

    public static final MapCodec<BananaPalmBlock> CODEC = createCodec(BananaPalmBlock::new);
    public static final IntProperty AGE = IntProperty.of("age", 0, 2);
    private static final VoxelShape SHAPE = Block.createCuboidShape(2, 0, 2, 14, 15, 14);

    public BananaPalmBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(AGE, 0));
    }

    @Override protected MapCodec<? extends PlantBlock> getCodec() { return CODEC; }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(AGE);
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected boolean canPlantOnTop(BlockState floor, BlockView world, BlockPos pos) {
        return floor.isSideSolidFullSquare(world, pos, Direction.UP);   // planches du raft OK
    }

    @Override
    public boolean canPlaceAt(BlockState state, WorldView world, BlockPos pos) {
        BlockPos below = pos.down();
        return canPlantOnTop(world.getBlockState(below), world, below);
    }

    @Override protected boolean hasRandomTicks(BlockState state) { return state.get(AGE) < 2; }

    @Override
    public void randomTick(BlockState state, ServerWorld world, BlockPos pos, Random random) {
        if (state.get(AGE) < 2 && random.nextFloat() < 0.35f) {
            world.setBlockState(pos, state.with(AGE, state.get(AGE) + 1), 2);
            world.playSound(null, pos, SoundEvents.BLOCK_BAMBOO_PLACE, SoundCategory.BLOCKS, 0.5f, 1.3f);
        }
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (state.get(AGE) < 2) return ActionResult.PASS;
        if (!world.isClient) {
            var rnd = world.random;
            dropStack(world, pos, new ItemStack(gg.echelon.harbor.HarborBlocks.BANANA, 2 + rnd.nextInt(3)));
            // le palmier porte aussi des noix de coco
            if (rnd.nextFloat() < 0.35f) {
                dropStack(world, pos, new ItemStack(gg.echelon.harbor.HarborFoods.WHOLE_COCONUT, 1));
            }
            if (rnd.nextFloat() < 0.30f) {
                dropStack(world, pos, new ItemStack(gg.echelon.harbor.HarborBlocks.BANANA_PALM_ITEM, 1));
            }
            if (player instanceof net.minecraft.server.network.ServerPlayerEntity spl)
                gg.echelon.harbor.game.Jobs.onBananaHarvest(spl);   // XP agriculteur
            world.setBlockState(pos, state.with(AGE, 0), 2);
            world.playSound(null, pos, SoundEvents.BLOCK_SWEET_BERRY_BUSH_PICK_BERRIES,
                    SoundCategory.BLOCKS, 1f, 0.9f);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public BlockState onBreak(World world, BlockPos pos, BlockState state, PlayerEntity player) {
        // bonus bois si le palmier est adulte
        if (!world.isClient && state.get(AGE) == 2) {
            dropStack(world, pos, new ItemStack(Items.JUNGLE_LOG, 1 + world.random.nextInt(2)));
        }
        return super.onBreak(world, pos, state, player);
    }
}
