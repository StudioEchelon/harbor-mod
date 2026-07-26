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
 * TABLE DE RECHERCHE (Phase 5) : clic droit = ouvre l'ARBRE DE RECHERCHE
 * ({@link gg.echelon.harbor.game.Research}). Bloc « meuble » simple — toute la
 * logique est serveur.
 */
public class ResearchTableBlock extends Block {

    public ResearchTableBlock(Settings settings) {
        super(settings);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity spl) {
            world.playSound(null, pos, SoundEvents.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.BLOCKS, 0.6f, 1.2f);
            gg.echelon.harbor.game.Research.open(spl);
        }
        return ActionResult.SUCCESS;
    }
}
