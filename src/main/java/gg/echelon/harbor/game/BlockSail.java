package gg.echelon.harbor.game;

import net.minecraft.block.BlockState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Structure physique d'un raft : flood-fill partagé par les systèmes qui ont
 * besoin de connaître l'étendue d'un raft à partir d'un bloc d'ancrage
 * (aperçu 3D /raft — {@link RaftPreview} — capture avant démolition, etc.).
 *
 * <p>Le radeau ne se déplace PLUS : c'est une structure statique en blocs
 * réels, dans le monde privé du joueur. Les anciens systèmes de navigation
 * (« voyage fantôme », puis le raft-entité de {@code /voile}) ont été retirés —
 * les collisions sont donc gérées nativement par Minecraft, à coût nul.</p>
 */
public final class BlockSail {

    /** plafond partagé — source unique : {@link Rafts#MAX_RAFT_BLOCKS}. */
    private static final int MAX_BLOCKS = Rafts.MAX_RAFT_BLOCKS;

    private BlockSail() {}

    /** structure du raft depuis un bloc d'ancrage (partagé avec l'aperçu 3D /raft). */
    public static Set<BlockPos> floodFill(ServerWorld world, BlockPos anchor) {
        return floodFill(world, anchor, MAX_BLOCKS);
    }

    /** variante avec plafond explicite (arrêt net une fois le cap atteint). */
    public static Set<BlockPos> floodFill(ServerWorld world, BlockPos anchor, int cap) {
        Set<BlockPos> found = new HashSet<>();
        if (world.getBlockState(anchor).isAir()) return found;
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(anchor);
        found.add(anchor);
        int minY = anchor.getY() - 4;
        while (!queue.isEmpty() && found.size() <= cap) {
            BlockPos p = queue.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = p.offset(d);
                if (n.getY() < minY || found.contains(n)) continue;
                BlockState st = world.getBlockState(n);
                if (st.isAir()) continue;
                if (!world.getFluidState(n).isEmpty()) {
                    // l'eau POSÉE SUR le raft (bassin d'arrosage des cultures)
                    // voyage avec — sinon la ferme sèche et les graines sautent.
                    boolean source = world.getFluidState(n).isStill();
                    var below = world.getBlockState(n.down());
                    boolean onRaft = !below.isAir() && world.getFluidState(n.down()).isEmpty();
                    if (!(source && onRaft)) continue;
                }
                found.add(n);
                queue.add(n);
            }
        }
        return found;
    }
}
