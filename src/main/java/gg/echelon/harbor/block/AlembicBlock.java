package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborAlembic;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * L'ALAMBIC EN SPHÈNE : clic droit direct pour nourrir (bouteille d'eau,
 * ingrédient, poudre de blaze) façon Raft, ou écran complet sinon. Le vrai
 * travail (brassage exclusif, ×4 plus rapide que le chaudron) est dans
 * {@link AlembicBlockEntity}.
 */
public class AlembicBlock extends BlockWithEntity {

    public static final MapCodec<AlembicBlock> CODEC = createCodec(AlembicBlock::new);

    public AlembicBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new AlembicBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborAlembic.ALEMBIC_BE) return null;
        return (w, p, s, be) -> ((AlembicBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof AlembicBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        if (hand.isOf(Items.BLAZE_POWDER) && HarborMachines.feedSlot(be, 2, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.7f, 1.3f);
            return ActionResult.SUCCESS;
        }
        if (MachineKind.isWaterBottle(hand) && HarborMachines.feedSlot(be, 0, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 0.7f, 1.0f);
            return ActionResult.SUCCESS;
        }
        if (AlembicBlockEntity.isIngredient(hand) && HarborMachines.feedSlot(be, 1, hand)) {
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_SPLASH, SoundCategory.BLOCKS, 0.6f, 1.2f);
            return ActionResult.SUCCESS;
        }
        if (hand.isEmpty() && !player.isSneaking() && HarborMachines.takeOutput(be, player)) {
            world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.8f, 1.0f);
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
