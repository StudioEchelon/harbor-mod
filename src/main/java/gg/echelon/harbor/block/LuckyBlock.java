package gg.echelon.harbor.block;

import gg.echelon.harbor.game.LuckyDrift;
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
 * LE LUCKY BLOCK — bloc doré au « ? ». On ne le RAMASSE pas : on le CASSE, et
 * casser tire une des {@value LuckyDrift#COUNT} issues de {@link LuckyDrift}
 * (tirage pondéré : ~45 % de bonnes, ~45 % de très chiantes, ~10 % de troll).
 *
 * <p>Choix d'implémentation :</p>
 * <ul>
 *   <li>{@code dropsNothing()} : aucun drop, la récompense EST l'événement ;</li>
 *   <li>l'événement est déclenché via {@code server.execute(...)}, donc APRÈS
 *       le retrait effectif du bloc — sinon un événement qui pose des blocs
 *       (cage, toile) verrait sa case écrasée par la casse en cours ;</li>
 *   <li>en créatif, rien ne se déclenche : on peut déplacer/décorer sans se
 *       prendre une embuscade à chaque coup de pioche.</li>
 * </ul>
 */
public class LuckyBlock extends Block {

    public LuckyBlock(Settings settings) {
        super(settings);
    }

    /**
     * CLIC DROIT — ouvre le CATALOGUE des issues. On inspecte avant de frapper.
     *
     * <p>Aucun conflit possible avec le tirage : celui-ci part de
     * {@link #onBreak}, c'est-à-dire à la CASSE du bloc, jamais au clic. Cette
     * méthode ne touche ni à {@code LuckyDrift.trigger} ni à la file d'attente
     * des issues, et ne révèle rien d'un tirage en cours — elle liste ce qui est
     * possible, point.</p>
     *
     * <p>Conflit avec la POSE d'un bloc en main : réglé à la vanilla, comme un
     * coffre. Clic droit accroupi = le bloc ne réagit pas, l'item en main
     * s'utilise / se pose normalement. Debout = catalogue. C'est le geste que le
     * joueur connaît déjà sur tous les blocs interactifs.</p>
     */
    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos,
                                 PlayerEntity player, BlockHitResult hit) {
        // accroupi : on rend la main à l'item tenu (pose de bloc, seau, etc.)
        if (player.isSneaking()) return ActionResult.PASS;
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity sp) LuckyDrift.openCatalog(sp);
        return ActionResult.SUCCESS;
    }

    @Override
    public BlockState onBreak(World world, BlockPos pos, BlockState state, PlayerEntity player) {
        if (world instanceof ServerWorld sw && player != null && !player.isCreative()) {
            Vec3d at = Vec3d.ofCenter(pos);
            // différé d'un tick-task : le bloc est déjà retiré quand l'issue s'applique
            sw.getServer().execute(() -> {
                if (player.isRemoved()) return;
                LuckyDrift.trigger(player, sw, at);
            });
        }
        return super.onBreak(world, pos, state, player);
    }
}
