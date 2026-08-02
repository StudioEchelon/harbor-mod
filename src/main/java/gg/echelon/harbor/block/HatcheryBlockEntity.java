package gg.echelon.harbor.block;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.WaterCreatureEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

/**
 * Cœur de l'ÉCLOSERIE — machine d'ÉLEVAGE, pas une usine à mobs :
 * <ul>
 *   <li>ne travaille que si elle est NOURRIE (kelp/herbes marines, 1 appât par
 *       éclosion, réserve max {@link #FUEL_CAP}) ;</li>
 *   <li>cadence LENTE : une tentative toutes les 45–90 s (tirée au hasard à
 *       chaque cycle) ;</li>
 *   <li>cap LOCAL : jamais plus de {@link #LOCAL_CAP} créatures aquatiques dans
 *       le rayon {@link #RADIUS} ;</li>
 *   <li>uniquement des PASSIFS marins (poissons du mod + calamars), spawnés
 *       dans l'EAU autour — jamais d'hostiles, jamais à sec.</li>
 * </ul>
 * Tick throttlé : tout est gaté au multiple de 20 ticks, le gros du travail ne
 * se fait qu'à l'échéance du minuteur.
 */
public class HatcheryBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** réserve d'appâts max. */
    public static final int FUEL_CAP = 64;
    /** rayon d'éclosion / de comptage (blocs). */
    public static final int RADIUS = 6;
    /** cap de créatures aquatiques dans le rayon. */
    public static final int LOCAL_CAP = 6;
    /** fenêtre entre deux tentatives : 45–90 s (900–1800 ticks). */
    public static final int SPAWN_MIN_TICKS = 900, SPAWN_MAX_TICKS = 1800;

    /**
     * VEILLEUSE (doctrine phare / grue) : sans appât, l'écloserie ne s'arrête
     * pas — elle ne réussit qu'une tentative sur {@value #IDLE_SLOWDOWN}, et
     * jamais l'espèce rare. L'appât est un BOOST, pas un interrupteur.
     */
    public static final int IDLE_SLOWDOWN = 3;

    private int fuel;
    /** ticks restants avant la prochaine tentative. */
    private int timer = SPAWN_MIN_TICKS;
    /** tentatives déjà sautées en veilleuse (persisté : sinon un rechargement de chunk remet à 0 et rien n'éclot jamais). */
    private int idleCycles;

    public HatcheryBlockEntity(BlockPos pos, BlockState state) {
        super(HarborNewItems.HATCHERY_BE, pos, state);
    }

    public int fuel() { return fuel; }

    /** secondes avant la prochaine tentative (affichage clic droit). */
    public int etaSeconds() { return Math.max(0, timer) / 20; }

    // ── écran DA métal (clic droit) ──────────────────────────────────────
    @Override
    public gg.echelon.harbor.screen.UtilityKind utilityKind() {
        return gg.echelon.harbor.screen.UtilityKind.HATCHERY;
    }

    /** {appâts, cap, ETA s, rayon, cap local}. */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> fuel;
                case 1 -> FUEL_CAP;
                case 2 -> etaSeconds();
                case 3 -> RADIUS;
                case 4 -> LOCAL_CAP;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    /** ajoute des appâts, renvoie le nombre réellement accepté. */
    public int addFuel(int n) {
        int accepted = Math.min(n, FUEL_CAP - fuel);
        if (accepted > 0) { fuel += accepted; markDirty(); }
        return accepted;
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 20 != 0) return;   // gate 1×/s

        boolean fed = fuel > 0;

        // respiration : soutenue quand elle est nourrie, réduite en veilleuse —
        // mais JAMAIS nulle, sinon le bloc se lit comme cassé.
        if (world.getTime() % (fed ? 60 : 200) == 0) {
            world.spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP,
                    pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5,
                    fed ? 3 : 1, 0.25, 0.1, 0.25, 0.01);
        }

        timer -= 20;
        if (timer > 0) return;
        timer = SPAWN_MIN_TICKS + world.random.nextInt(SPAWN_MAX_TICKS - SPAWN_MIN_TICKS + 1);
        markDirty();

        if (!fed) {
            // VEILLEUSE au lieu du « return » sec : une éclosion sur IDLE_SLOWDOWN.
            if (++idleCycles < IDLE_SLOWDOWN) return;
            idleCycles = 0;
        } else {
            idleCycles = 0;
        }

        // cap local : on compte TOUTES les créatures aquatiques du rayon
        Box box = new Box(pos).expand(RADIUS);
        int nearby = world.getEntitiesByClass(WaterCreatureEntity.class, box, e -> e.isAlive()).size();
        if (nearby >= LOCAL_CAP) return;

        // cherche un bloc d'EAU dans le rayon (12 essais, y ±2)
        BlockPos spot = null;
        for (int i = 0; i < 12 && spot == null; i++) {
            BlockPos p = pos.add(world.random.nextInt(RADIUS * 2 + 1) - RADIUS,
                    world.random.nextInt(5) - 2,
                    world.random.nextInt(RADIUS * 2 + 1) - RADIUS);
            if (world.getFluidState(p).isIn(FluidTags.WATER)
                    && world.getFluidState(p.up()).isIn(FluidTags.WATER)) {
                spot = p;
            }
        }
        if (spot == null) return;   // pas d'eau autour : rien ne naît, rien n'est consommé

        // uniquement des passifs marins : poissons du mod + calamar vanilla.
        // En veilleuse : rendement moindre — jamais l'espèce rare (baudroie).
        int roll = world.random.nextInt(100);
        EntityType<?> type = !fed ? (roll < 60 ? Harbor.LANTERNFISH : EntityType.SQUID)
                : roll < 45 ? Harbor.LANTERNFISH
                : roll < 80 ? EntityType.SQUID
                : Harbor.ABYSS_ANGLER;
        var spawned = type.spawn(world, spot, SpawnReason.SPAWNER);
        if (spawned == null) return;

        if (fed) fuel--;
        markDirty();
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                spot.getX() + 0.5, spot.getY() + 0.6, spot.getZ() + 0.5,
                6, 0.35, 0.35, 0.35, 0.01);
        world.spawnParticles(ParticleTypes.BUBBLE,
                spot.getX() + 0.5, spot.getY() + 0.6, spot.getZ() + 0.5,
                14, 0.35, 0.35, 0.35, 0.03);
        world.playSound(null, spot, SoundEvents.ENTITY_TROPICAL_FISH_FLOP,
                SoundCategory.BLOCKS, 0.7f, 1.1f);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Timer", timer);
        nbt.putInt("IdleCycles", idleCycles);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        fuel = Math.max(0, Math.min(FUEL_CAP, nbt.getInt("Fuel")));
        if (nbt.contains("Timer")) {
            timer = Math.max(20, Math.min(SPAWN_MAX_TICKS, nbt.getInt("Timer")));
        }
        idleCycles = Math.max(0, Math.min(IDLE_SLOWDOWN, nbt.getInt("IdleCycles")));
    }
}
