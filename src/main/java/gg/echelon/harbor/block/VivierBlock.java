package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.game.Species;
import gg.echelon.harbor.item.BocalCreatureItem;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * VIVIER — bac vitré posé sur le raft. Clic droit avec un BOCAL = y déposer la
 * créature ; clic droit à mains nues = ouvrir l'écran (nourriture + plorts) ;
 * ⇧ + clic droit = récolter d'un coup toute la production en attente.
 */
public class VivierBlock extends BlockWithEntity {

    public static final MapCodec<VivierBlock> CODEC = createCodec(VivierBlock::new);
    private static final VoxelShape SHAPE = createCuboidShape(0, 0, 0, 16, 12, 16);

    public VivierBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new VivierBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == gg.echelon.harbor.HarborRanch.VIVIER_BE
                ? (w, p, s, be) -> VivierBlockEntity.tick(w, p, s, (VivierBlockEntity) be)
                : null;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof VivierBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // 1) bocal en main → déposer la créature (autorité serveur, anti-dupe)
        if (hand.getItem() instanceof BocalCreatureItem) {
            Species sp = BocalCreatureItem.species(hand);
            if (sp == null) {
                player.sendMessage(Text.translatable("harbor.vivier.jar_empty"), true);
                return ActionResult.SUCCESS;
            }
            if (be.tryDeposit(sp.id())) {
                if (!player.getAbilities().creativeMode) hand.decrement(1);
                world.playSound(null, pos, SoundEvents.ITEM_BUCKET_EMPTY_FISH, SoundCategory.BLOCKS, 0.8f, 1.1f);
                player.sendMessage(Text.translatable("harbor.vivier.deposited",
                        Text.translatable(sp.nameKey()), be.count(), VivierBlockEntity.MAX_CREATURES), true);
            } else {
                player.sendMessage(Text.translatable("harbor.vivier.deposit_fail"), true);
            }
            return ActionResult.SUCCESS;
        }

        if (be.isEmpty()) {
            player.sendMessage(Text.translatable("harbor.vivier.needs_creature"), true);
            return ActionResult.SUCCESS;
        }

        // façon Raft : la nourriture préférée en main → on la jette dans le bac
        Species cur = Species.byId(be.species());
        if (cur != null && !hand.isEmpty() && hand.getItem() == cur.preferredFood()
                && HarborMachines.feedSlot(be, 0, hand)) {
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_EAT, SoundCategory.BLOCKS, 0.8f, 1.2f);
            return ActionResult.SUCCESS;
        }

        // 2) ⇧ + clic droit → récolte-éclair de toute la pile de plorts
        if (player.isSneaking()) {
            be.onOpenAccrue();
            int harvested = 0;
            for (int i = be.kind().inputs(); i < be.size(); i++) {
                ItemStack out = be.getStack(i);
                if (out.isEmpty()) continue;
                harvested += out.getCount();
                if (!player.giveItemStack(out.copy())) player.dropItem(out.copy(), false);
                be.setStack(i, ItemStack.EMPTY);
            }
            be.markDirty();
            if (harvested > 0) {
                world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.7f, 1.3f);
                player.sendMessage(Text.translatable("harbor.vivier.harvested", harvested), true);
            } else {
                player.sendMessage(Text.translatable("harbor.vivier.empty_harvest"), true);
            }
            return ActionResult.SUCCESS;
        }

        // 3) clic droit simple → on rattrape la prod puis on ouvre l'écran
        be.onOpenAccrue();
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
