package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/**
 * Cœur du PHARE DÉFENSIF — défense PASSIVE, pas une tourelle :
 * <ul>
 *   <li>ne tire que NOURRI (charbon/blaze powder, réserve {@link #FUEL_CAP}) ;
 *       1 combustible consommé par {@link #BURN_TICKS_PER_FUEL} ticks de TIR
 *       effectif (~2 min de faisceau actif) ;</li>
 *   <li>scan toutes les 2 s : verrouille le mob HOSTILE le plus proche dans
 *       {@link #RANGE} blocs (UN SEUL verrou, gardé tant qu'il reste valide) ;</li>
 *   <li>dégâts MODÉRÉS : la cible prend feu 4 s + {@link #TICK_DAMAGE} de
 *       dégâts de lumière chaque seconde ; sous l'eau, pas de feu → dégâts
 *       directs {@link #WET_DAMAGE} à la place ;</li>
 *   <li>la cible verrouillée est synchronisée au client via le NBT du
 *       BlockEntity ({@code TargetId}) pour que le BER dessine le faisceau.</li>
 * </ul>
 */
public class LighthouseBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** réserve de combustible max (items). */
    public static final int FUEL_CAP = 32;
    /** portée de verrouillage (blocs). */
    public static final int RANGE = 20;
    /** 1 combustible par ~2 min de faisceau ACTIF (2400 ticks). */
    public static final int BURN_TICKS_PER_FUEL = 2400;
    /** dégâts de lumière par seconde sur cible sèche (le feu fait le reste). */
    public static final float TICK_DAMAGE = 1.0f;
    /** dégâts par seconde sur cible immergée (compense l'absence de feu). */
    public static final float WET_DAMAGE = 2.5f;
    /** hauteur de la lanterne au-dessus du bloc (pour l'origine du scan/faisceau). */
    public static final double LANTERN_Y = 4.0;

    private int fuel;
    /** ticks de tir accumulés depuis le dernier combustible consommé. */
    private int burn;
    /**
     * horloge LOCALE du phare (incrémentée à chaque tick du ticker), non persistée.
     * <p>NB : {@code world.getTime()} fonctionne AUSSI dans les mondes-radeau —
     * {@code RuntimeWorldProperties} (Fantasy) hérite de {@code UnmodifiableLevelProperties}
     * sans redéfinir {@code getTime()}, seul {@code getTimeOfDay()} est figé. L'horloge
     * locale est gardée pour une autre raison : elle désynchronise les phares entre eux
     * (chacun démarre à un tick différent) au lieu de les faire tous scanner sur le même
     * tick, ce qui étale la charge serveur.
     */
    private int clock;
    /** id d'entité de la cible verrouillée, -1 si aucune (synchronisé client). */
    private int targetId = -1;

    public LighthouseBlockEntity(BlockPos pos, BlockState state) {
        super(HarborNewItems.LIGHTHOUSE_BE, pos, state);
    }

    public int fuel() { return fuel; }
    public boolean lit() { return fuel > 0; }
    public boolean hasTarget() { return targetId >= 0; }
    /** id de la cible pour le BER (résolue par getEntityById côté client). */
    public int targetId() { return targetId; }

    /** ajoute du combustible, renvoie le nombre réellement accepté. */
    public int addFuel(int n) {
        int accepted = Math.min(n, FUEL_CAP - fuel);
        if (accepted > 0) { fuel += accepted; markDirty(); sync(); }
        return accepted;
    }

    // ── écran DA métal (clic droit) ──────────────────────────────────────
    @Override
    public gg.echelon.harbor.screen.UtilityKind utilityKind() {
        return gg.echelon.harbor.screen.UtilityKind.LIGHTHOUSE;
    }

    /** {combustible, cap, lanterne allumée, cible verrouillée, portée}. */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> fuel;
                case 1 -> FUEL_CAP;
                case 2 -> lit() ? 1 : 0;
                case 3 -> hasTarget() ? 1 : 0;
                case 4 -> RANGE;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    /** point d'émission du faisceau (centre de la lanterne). */
    private Vec3d lanternPos() {
        return new Vec3d(pos.getX() + 0.5, pos.getY() + LANTERN_Y, pos.getZ() + 0.5);
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;
        clock++;                                   // horloge locale, voir doc du champ
        if (clock % 20 != 0) return;               // gate 1×/s

        // ── re-scan / validation du verrou toutes les 2 s ──
        if (clock % 40 == 0) {
            retarget(world);
        }

        LivingEntity target = resolveTarget(world);
        if (target == null) return;

        // ── tir : feu + petits dégâts de lumière, 1×/s tant que verrouillé ──
        // Sans combustible le phare fonctionne quand même, en veilleuse (dégâts
        // réduits, pas de mise à feu) : posé, il DOIT visiblement faire quelque
        // chose. Le combustible est un boost, pas un interrupteur — un phare
        // muet à la pose se lit comme un bloc cassé.
        boolean fed = fuel > 0;
        boolean wet = target.isSubmergedInWater() || target.isTouchingWaterOrRain();
        if (wet) {
            target.damage(world.getDamageSources().magic(), fed ? WET_DAMAGE : WET_DAMAGE * 0.4f);
        } else {
            if (fed) target.setOnFireFor(4);
            target.damage(world.getDamageSources().magic(), fed ? TICK_DAMAGE : TICK_DAMAGE * 0.5f);
        }
        // feedback visible à CHAQUE tick de dégât : impact lumineux + flammes
        world.spawnParticles(ParticleTypes.END_ROD,
                target.getX(), target.getBodyY(0.5), target.getZ(),
                4, 0.2, 0.3, 0.2, 0.02);
        world.spawnParticles(wet ? ParticleTypes.BUBBLE_POP : ParticleTypes.FLAME,
                target.getX(), target.getBodyY(0.6), target.getZ(),
                6, 0.25, 0.35, 0.25, 0.01);

        // combustible : 1 item par BURN_TICKS_PER_FUEL ticks de tir effectif.
        // En veilleuse (fuel == 0) il n'y a rien à consommer : le phare tire
        // faiblement mais indéfiniment, il ne s'éteint jamais complètement.
        if (fed) {
            burn += 20;
            if (burn >= BURN_TICKS_PER_FUEL) {
                burn = 0;
                fuel = Math.max(0, fuel - 1);
                markDirty();
                sync();                            // la lanterne passe en veilleuse côté client
            }
        }
    }

    /** valide le verrou courant ou cherche le mob hostile le plus proche. */
    private void retarget(ServerWorld world) {
        Vec3d origin = lanternPos();

        // verrou courant encore valide ? on le garde (UN SEUL verrou).
        LivingEntity current = resolveTarget(world);
        if (current != null) return;

        Box box = Box.of(origin, RANGE * 2.0, RANGE * 2.0, RANGE * 2.0);
        HostileEntity best = null;
        double bestSq = (double) RANGE * RANGE;
        for (HostileEntity e : world.getEntitiesByClass(HostileEntity.class, box,
                e -> e.isAlive() && !e.isRemoved())) {
            double d = e.squaredDistanceTo(origin);
            if (d <= bestSq) { bestSq = d; best = e; }
        }
        if (best != null) {
            setTarget(world, best.getId());
            // souffle de lumière au verrouillage
            world.playSound(null, pos, SoundEvents.BLOCK_BEACON_ACTIVATE,
                    SoundCategory.BLOCKS, 0.8f, 1.5f);
        } else if (targetId >= 0) {
            setTarget(world, -1);
        }
    }

    /** résout la cible verrouillée, ou {@code null} si elle n'est plus valide. */
    private LivingEntity resolveTarget(ServerWorld world) {
        if (targetId < 0) return null;
        Entity e = world.getEntityById(targetId);
        if (e instanceof LivingEntity le && le.isAlive() && !le.isRemoved()
                && le.squaredDistanceTo(lanternPos()) <= (double) RANGE * RANGE) {
            return le;
        }
        setTarget(world, -1);
        return null;
    }

    /** change la cible et pousse la synchro client (markDirty + updateListeners). */
    private void setTarget(ServerWorld world, int id) {
        if (targetId == id) return;
        targetId = id;
        markDirty();
        sync();
    }

    private void sync() {
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── persistance + synchro client (le BER lit TargetId) ─────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Burn", burn);
        nbt.putInt("TargetId", targetId);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        fuel = Math.max(0, Math.min(FUEL_CAP, nbt.getInt("Fuel")));
        burn = Math.max(0, nbt.getInt("Burn"));
        targetId = nbt.contains("TargetId") ? nbt.getInt("TargetId") : -1;
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) {
        return createNbt(lookup);
    }
}
