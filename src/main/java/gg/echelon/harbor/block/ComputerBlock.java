package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.HorizontalFacingBlock;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Ordinateur de survie : clic droit = HarborOS (marché + annonces).
 * Sans ANTENNE à ≤ 10 blocs avec vue du ciel : pas de signal.
 */
public class ComputerBlock extends HorizontalFacingBlock {

    public static final com.mojang.serialization.MapCodec<ComputerBlock> CODEC = createCodec(ComputerBlock::new);

    public ComputerBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(Properties.HORIZONTAL_FACING, net.minecraft.util.math.Direction.NORTH));
    }

    @Override protected com.mojang.serialization.MapCodec<? extends HorizontalFacingBlock> getCodec() { return CODEC; }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(Properties.HORIZONTAL_FACING);
    }

    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        return getDefaultState().with(Properties.HORIZONTAL_FACING, ctx.getHorizontalPlayerFacing().getOpposite());
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;

        // signal : une antenne proche avec le ciel dégagé
        boolean signal = false;
        for (BlockPos p : BlockPos.iterate(pos.add(-10, -4, -10), pos.add(10, 10, 10))) {
            if (world.getBlockState(p).getBlock() instanceof AntennaBlock && world.isSkyVisible(p.up())) {
                signal = true;
                break;
            }
        }
        if (!signal) {
            gg.echelon.harbor.game.Notify.action(player, Text.literal("§c✖ AUCUN SIGNAL §7— pose une §fantenne§7 à moins de 10 blocs, ciel dégagé."));
            world.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.BLOCKS, 0.8f, 0.6f);
            return ActionResult.SUCCESS;
        }
        world.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(), SoundCategory.BLOCKS, 0.7f, 1.6f);
        if (player instanceof ServerPlayerEntity spl) {
            // COMPTOIR (Phase 3) : un cargo lourd en main/inventaire ? Le terminal
            // le rachète (CoinZ + réputation) au lieu d'ouvrir la boutique.
            if (gg.echelon.harbor.game.Cargo.carrying(spl)) {
                gg.echelon.harbor.game.Cargo.sellCargoHere(spl);
            } else {
                gg.echelon.harbor.game.Market.open(spl);
            }
        }
        return ActionResult.SUCCESS;
    }
}
