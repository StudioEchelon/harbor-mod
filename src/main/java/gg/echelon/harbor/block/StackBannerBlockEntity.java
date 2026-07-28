package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.StackMobs;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/**
 * Cœur de la BANNIÈRE DE STACK — une bannière plantée rassemble les mobs
 * alentour en piles ({@link StackMobs}) au lieu de les laisser s'entasser
 * entité par entité.
 *
 * <p>Elle ne fait apparaître <b>rien</b> (ce n'est pas un spawner) et ne tue
 * <b>rien</b> : elle absorbe les doublons dans un porteur unique qui porte le
 * compteur. Le joueur doit toujours tuer N fois pour vider une pile de N, et
 * chaque mise à mort rend son lot complet de butin et d'XP — la bannière change
 * le nombre d'entités qui tournent, jamais ce que ça rapporte.</p>
 *
 * <h3>Perf</h3>
 * C'est tout l'intérêt du bloc, donc il ne doit pas coûter plus qu'il ne
 * rapporte : le balayage est gaté à un multiple de {@link #INTERVAL} ticks
 * <b>et</b> exige un joueur dans {@link #ACTIVATE_RANGE} blocs. Une bannière
 * oubliée au fond d'une île ne coûte donc qu'une comparaison entière par tick.
 */
public class StackBannerBlockEntity extends BlockEntity {

    /** rayon de rassemblement, en blocs. */
    public static final double RADIUS = 5.0;
    /** taille maximale d'une pile constituée par la bannière. */
    public static final int CAP = 250;
    /** un balayage toutes les 3 s. */
    private static final int INTERVAL = 60;
    /** portée du joueur qui « réveille » la bannière. */
    private static final int ACTIVATE_RANGE = 32;

    /** total absorbé depuis la pose — sert au retour au clic droit. */
    private int merged = 0;

    public StackBannerBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.STACK_BANNER_BE, pos, state);
    }

    public int merged() { return merged; }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % INTERVAL != 0) return;
        double cx = pos.getX() + 0.5, cy = pos.getY() + 1.0, cz = pos.getZ() + 0.5;
        if (world.getClosestPlayer(cx, cy, cz, ACTIVATE_RANGE, false) == null) return;

        int removed = StackMobs.mergeArea(world, new Vec3d(cx, cy, cz), RADIUS, CAP);
        if (removed <= 0) return;

        merged += removed;
        markDirty();
        // la bannière « aspire » : gerbe visible au moment exact de la fusion
        world.spawnParticles(ParticleTypes.ENCHANT, cx, cy + 0.6, cz,
                8 + Math.min(24, removed * 2), RADIUS * 0.35, 0.4, RADIUS * 0.35, 0.02);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Merged", merged);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        merged = nbt.contains("Merged") ? Math.max(0, nbt.getInt("Merged")) : 0;
    }
}
