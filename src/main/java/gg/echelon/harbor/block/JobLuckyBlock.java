package gg.echelon.harbor.block;

import gg.echelon.harbor.game.JobLucky;
import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * LE LUCKY BLOCK DE MÉTIER — un par métier ({@link Jobs.Job}), gagné à chaque
 * montée de niveau. On ne le ramasse pas : on le CASSE, et casser tire une des
 * {@value JobLucky#COUNT} issues THÉMATISÉES du métier ({@link JobLucky}).
 *
 * <p>Structure recopiée de {@link NitroLuckyBlock} (mêmes invariants : créatif
 * inerte, déclenchement différé d'un tick-task, {@code dropsNothing()} côté
 * enregistrement). Un seul fichier pour les 5 blocs : le métier est un champ.</p>
 */
public class JobLuckyBlock extends Block {

    private final Jobs.Job job;

    public JobLuckyBlock(Jobs.Job job, Settings settings) {
        super(settings);
        this.job = job;
    }

    public Jobs.Job job() { return job; }

    /** clic droit : une ligne d'aperçu (jamais de tirage — celui-ci part de la casse). */
    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos,
                                 PlayerEntity player, BlockHitResult hit) {
        if (player.isSneaking()) return ActionResult.PASS;   // pose de bloc, seau…
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity sp) JobLucky.describe(sp, job);
        return ActionResult.SUCCESS;
    }

    @Override
    public BlockState onBreak(World world, BlockPos pos, BlockState state, PlayerEntity player) {
        if (world instanceof ServerWorld sw && player != null && !player.isCreative()) {
            Vec3d at = Vec3d.ofCenter(pos);
            // différé d'un tick-task : le bloc est déjà retiré quand l'issue s'applique
            sw.getServer().execute(() -> {
                if (player.isRemoved()) return;
                JobLucky.trigger(job, player, sw, at);
            });
        }
        return super.onBreak(world, pos, state, player);
    }
}
