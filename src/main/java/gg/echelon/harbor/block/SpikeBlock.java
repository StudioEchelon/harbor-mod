package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SPIKES en minerais custom : bloc bas (pointes) qui inflige des dégâts à
 * TOUTE entité qui marche/entre en collision dessus. Les dégâts croissent avec
 * le palier (paramètre {@code damage}). Un court cooldown par entité évite de
 * vider une barre de vie en un seul tick. Aucun gating (c'est un piège).
 */
public class SpikeBlock extends Block {

    /** pointes basses : ~0.5 de haut, on peut marcher dedans. */
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 8, 15);

    /** dégâts par déclenchement, échelonnés selon le minerai. */
    public final float damage;
    /** cooldown (ticks) entre deux dégâts pour une même entité. */
    private static final long COOLDOWN = 10L;

    /** dernier tick de dégât par entité (léger, purgé au fil de l'eau). */
    private final Map<UUID, Long> lastHit = new HashMap<>();

    public SpikeBlock(Settings settings, float damage) {
        super(settings);
        this.damage = damage;
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected void onEntityCollision(BlockState state, World world, BlockPos pos, Entity entity) {
        if (world.isClient) return;
        long now = world.getTime();
        UUID id = entity.getUuid();
        Long last = lastHit.get(id);
        if (last != null && now - last < COOLDOWN) return;
        if (entity.damage(world.getDamageSources().cactus(), damage)) {
            lastHit.put(id, now);
        } else {
            // même sans dégâts effectifs (invulnérabilité), on garde un cooldown
            lastHit.put(id, now);
        }
        // purge légère pour ne pas fuir la mémoire sur un piège très fréquenté
        if (lastHit.size() > 256) {
            lastHit.entrySet().removeIf(e -> now - e.getValue() > 200L);
        }
    }
}
