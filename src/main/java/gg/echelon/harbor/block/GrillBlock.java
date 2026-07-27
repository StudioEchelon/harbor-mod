package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** GRILL : clic droit → interface (entrée cru / sortie cuit + barre de cuisson). */
public class GrillBlock extends BlockWithEntity {

    public static final MapCodec<GrillBlock> CODEC = createCodec(GrillBlock::new);

    public GrillBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new GrillBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborRaftItems.GRILL_BE) return null;
        return (w, p, s, be) -> ((GrillBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof GrillBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // façon Raft : des planches en main → on nourrit le feu directement
        if (MachineKind.isFuel(hand) && HarborMachines.feedSlot(be, 1, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_AXE_STRIP, SoundCategory.BLOCKS, 0.8f, 0.9f);
            return ActionResult.SUCCESS;
        }

        // du cru en main → il part droit sur la grille
        if (!hand.isEmpty() && be.cookable((ServerWorld) world, hand)
                && HarborMachines.feedSlot(be, 0, hand)) {
            world.playSound(null, pos, SoundEvents.BLOCK_CAMPFIRE_CRACKLE, SoundCategory.BLOCKS, 0.8f, 1.1f);
            return ActionResult.SUCCESS;
        }

        // main vide → on ramasse ce qui est cuit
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
