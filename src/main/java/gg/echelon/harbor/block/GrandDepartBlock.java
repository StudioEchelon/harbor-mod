package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * GRAND DÉPART (Phase 5) : l'autel du PRESTIGE. Clic droit = lance le rituel
 * volontaire à double confirmation ({@link gg.echelon.harbor.game.Prestige}).
 * Ne wipe JAMAIS tout seul — le bloc ne fait qu'ouvrir la confirmation.
 */
public class GrandDepartBlock extends Block {

    public GrandDepartBlock(Settings settings) {
        super(settings);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity spl) {
            world.playSound(null, pos, SoundEvents.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 0.7f, 0.8f);
            gg.echelon.harbor.game.Prestige.beginRitual(spl);
        }
        return ActionResult.SUCCESS;
    }
}
