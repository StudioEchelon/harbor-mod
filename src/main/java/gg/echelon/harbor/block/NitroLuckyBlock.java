package gg.echelon.harbor.block;

import gg.echelon.harbor.game.NitroLucky;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * LE LUCKY BLOCK NITRO — jumeau VIOLET du lucky block doré. On ne le ramasse
 * pas : on le CASSE, et casser tire une des {@value NitroLucky#COUNT} issues
 * de {@link NitroLucky} — toutes différentes de celles du bloc classique, et
 * toutes orientées prestige (aucune punition).
 *
 * <p>Fichier volontairement SÉPARÉ de {@code LuckyBlock} : ce dernier est en
 * cours de retouche par un autre chantier. La structure est copiée à
 * l'identique parce que les invariants (créatif inerte, déclenchement différé
 * d'un tick-task) sont les bons.</p>
 */
public class NitroLuckyBlock extends Block {

    public NitroLuckyBlock(Settings settings) {
        super(settings);
    }

    @Override
    public BlockState onBreak(World world, BlockPos pos, BlockState state, PlayerEntity player) {
        if (world instanceof ServerWorld sw && player != null && !player.isCreative()) {
            Vec3d at = Vec3d.ofCenter(pos);
            // différé d'un tick-task : le bloc est déjà retiré quand l'issue s'applique
            sw.getServer().execute(() -> {
                if (player.isRemoved()) return;
                NitroLucky.trigger(player, sw, at);
            });
        }
        return super.onBreak(world, pos, state, player);
    }
}
