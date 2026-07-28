package gg.echelon.harbor.block;

import gg.echelon.harbor.game.LuckyDrift;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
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
