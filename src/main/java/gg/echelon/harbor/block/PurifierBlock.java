package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.game.Thirst;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.item.ItemStack;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** PURIFICATEUR D'EAU : clic droit → interface (récipient + barre de
 *  distillation). Raccourci conservé : accroupi + main nue = boire. */
public class PurifierBlock extends BlockWithEntity {

    public static final MapCodec<PurifierBlock> CODEC = createCodec(PurifierBlock::new);

    public PurifierBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new PurifierBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborBlocks.PURIFIER_BE) return null;
        return (w, p, s, be) -> ((PurifierBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof PurifierBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // raccourci : accroupi + main nue = boire une gorgée d'eau douce
        if (player.isSneaking() && hand.isEmpty() && player instanceof ServerPlayerEntity spl
                && be.charges > 0) {
            be.charges--;
            be.markDirty();
            Thirst.drink(spl, 7f);
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_DRINK, SoundCategory.BLOCKS, 0.9f, 1.0f);
            return ActionResult.SUCCESS;
        }

        // façon Raft : des planches en main → on nourrit le feu directement
        if (MachineKind.isFuel(hand) && HarborMachines.feedSlot(be, 1, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_AXE_STRIP, SoundCategory.BLOCKS, 0.8f, 0.9f);
            return ActionResult.SUCCESS;
        }

        // gourde en main + charge prête → elle se remplit dans la main
        if (hand.getItem() instanceof CanteenItem canteen && !canteen.isFull(hand)
                && hand.getCount() == 1 && be.charges > 0) {
            be.charges--;
            canteen.fill(hand);
            be.markDirty();
            world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.1f);
            return ActionResult.SUCCESS;
        }

        // main vide → on récupère la gourde pleine qui attend en sortie
        if (hand.isEmpty() && !player.isSneaking() && HarborMachines.takeOutput(be, player)) {
            world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.8f, 1.1f);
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
