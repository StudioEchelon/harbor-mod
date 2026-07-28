package gg.echelon.harbor.block;

import gg.echelon.harbor.game.RelicForge;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

/**
 * FORGE DES RELIQUES — bloc de la station qui fait monter les reliques de
 * métier d'un palier ({@link RelicForge}). Aucune texture neuve : le modèle
 * recompose des textures vanilla (enclume + tuiles d'ardoise).
 *
 * <p>Clic droit = forger le palier suivant de la relique tenue en main.
 * Sneak + clic droit = devis (coût exact, rien n'est débité).</p>
 */
public class RelicForgeBlock extends Block {

    public RelicForgeBlock(Settings settings) { super(settings); }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(player instanceof ServerPlayerEntity pl)) return ActionResult.PASS;
        if (player.isSneaking()) {
            RelicForge.quote(pl, pos);
        } else {
            RelicForge.upgrade(pl, pos);
        }
        return ActionResult.CONSUME;
    }

    /** braises et étincelles : le bloc se signale de loin comme une forge vivante. */
    @Override
    public void randomDisplayTick(BlockState state, World world, BlockPos pos, Random random) {
        if (random.nextInt(3) != 0) return;
        double x = pos.getX() + 0.5 + (random.nextDouble() - 0.5) * 0.5;
        double y = pos.getY() + 1.02;
        double z = pos.getZ() + 0.5 + (random.nextDouble() - 0.5) * 0.5;
        world.addParticle(ParticleTypes.SMALL_FLAME, x, y, z, 0.0, 0.015, 0.0);
        if (random.nextInt(4) == 0) {
            world.addParticle(ParticleTypes.ENCHANT, x, y + 0.9, z, 0.0, -0.08, 0.0);
        }
    }
}
