package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.game.Thirst;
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
        // raccourci : accroupi + main nue = boire une gorgée d'eau douce
        if (!world.isClient && player.isSneaking() && player instanceof ServerPlayerEntity spl
                && world.getBlockEntity(pos) instanceof PurifierBlockEntity be && be.charges > 0) {
            be.charges--;
            be.markDirty();
            Thirst.drink(spl, 7f);
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_DRINK, SoundCategory.BLOCKS, 0.9f, 1.0f);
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
