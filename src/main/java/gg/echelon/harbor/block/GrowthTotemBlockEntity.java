package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAgriculture;
import gg.echelon.harbor.util.PlantGrowth;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

/**
 * Cœur du TOTEM DE CROISSANCE. Budget de perf verrouillé :
 * <ul>
 *   <li>tick gaté <b>1×/s</b> (multiple de 20 ticks) — le reste du temps le
 *       ticker repart immédiatement ;</li>
 *   <li>au plus {@value #SAMPLES} positions TIRÉES AU HASARD sont lues par
 *       seconde dans le cube de rayon {@value #RADIUS} (jamais un balayage
 *       complet : ce serait 13³ = 2197 lectures/s et par totem) ;</li>
 *   <li>au plus {@value #MAX_GROWS} plantes poussent réellement par seconde,
 *       le tirage s'arrête dès que le quota est atteint ;</li>
 *   <li>rien du tout si aucun joueur n'est à moins de 32 blocs — un totem
 *       oublié au fond d'un chunk chargé ne coûte rien.</li>
 * </ul>
 */
public class GrowthTotemBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** rayon d'action (blocs). */
    public static final int RADIUS = 6;
    /** positions tirées au sort par seconde. */
    public static final int SAMPLES = 24;
    /** plantes poussées au maximum par seconde. */
    public static final int MAX_GROWS = 3;
    /** au-delà, plus aucun joueur ne regarde : le totem se met en veille. */
    private static final double IDLE_RANGE = 32;

    private int grownTotal;

    public GrowthTotemBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAgriculture.GROWTH_TOTEM_BE, pos, state);
    }

    public int grownTotal() { return grownTotal; }

    // ── écran DA métal (clic droit) ──────────────────────────────────────
    @Override
    public gg.echelon.harbor.screen.UtilityKind utilityKind() {
        return gg.echelon.harbor.screen.UtilityKind.GROWTH_TOTEM;
    }

    /** {rayon, pousses provoquées, pousses max / s}. */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> RADIUS;
                case 1 -> grownTotal;
                case 2 -> MAX_GROWS;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 20 != 0) return;   // gate 1×/s
        if (world.getClosestPlayer(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                IDLE_RANGE, false) == null) return;

        // halo vert discret : quelques particules montantes, 1 fois sur 2
        if (world.getTime() % 40 == 0) {
            world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                    pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                    3, 0.22, 0.15, 0.22, 0.0);
            world.spawnParticles(ParticleTypes.COMPOSTER,
                    pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5,
                    2, 0.3, 0.05, 0.3, 0.02);
        }

        int grown = 0;
        for (int i = 0; i < SAMPLES && grown < MAX_GROWS; i++) {
            BlockPos p = pos.add(
                    world.random.nextInt(RADIUS * 2 + 1) - RADIUS,
                    world.random.nextInt(RADIUS * 2 + 1) - RADIUS,
                    world.random.nextInt(RADIUS * 2 + 1) - RADIUS);
            BlockState st = world.getBlockState(p);
            if (!PlantGrowth.isCrop(st)) continue;
            if (!PlantGrowth.push(world, p, st)) continue;

            grown++;
            grownTotal++;
            world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                    p.getX() + 0.5, p.getY() + 0.4, p.getZ() + 0.5,
                    4, 0.25, 0.25, 0.25, 0.01);
        }

        if (grown > 0) {
            markDirty();
            if (world.random.nextInt(4) == 0) {
                world.playSound(null, pos, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                        SoundCategory.BLOCKS, 0.22f, 1.7f);
            }
        }
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Grown", grownTotal);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        grownTotal = Math.max(0, nbt.getInt("Grown"));
    }
}
