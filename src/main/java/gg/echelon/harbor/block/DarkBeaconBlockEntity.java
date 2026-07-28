package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Cœur du PHARE D'OMBRE — la contrepartie du {@link LighthouseBlockEntity}.
 *
 * <h2>Pourquoi les deux phares ne font pas doublon</h2>
 * Le phare LUMINEUX est une arme de <b>focus</b> : un seul verrou, gros dégâts
 * sur la durée (feu + rayon), il liquide vite <b>un</b> ennemi isolé mais reste
 * inutile face à une horde — pendant qu'il brûle un zombie, les neuf autres
 * arrivent intacts.
 * <p>Le phare SOMBRE est une arme de <b>zone et de contrôle</b> : aucune cible
 * privilégiée, il pose une nappe d'ombre de {@link #RADIUS} blocs qui applique
 * à <b>tous</b> les hostiles présents des dégâts de flétrissure faibles mais
 * ininterrompus, un ralentissement, un affaiblissement — et surtout deux effets
 * que le lumineux n'a pas :
 * <ul>
 *   <li><b>anti-régénération</b> : tant qu'un mob est dans la nappe, sa vie est
 *       plafonnée à son minimum observé ({@link #healthCap}) — il ne récupère
 *       plus un seul demi-cœur, ni naturellement, ni par potion, ni par
 *       absorption ;</li>
 *   <li><b>anti-fuite</b> : au-delà de {@link #TETHER_FROM} % du rayon, la
 *       nappe le tire vers le phare — un mob blessé ne peut pas décrocher pour
 *       se refaire une santé plus loin.</li>
 * </ul>
 * Seul, le sombre ne tue presque personne (dégâts très faibles). Seul, le
 * lumineux se fait déborder. <b>Ensemble</b>, le sombre use, fige et interdit
 * le soin de tout le groupe pendant que le lumineux exécute les cibles une à
 * une : deux phares différents valent bien plus que deux fois le même.
 *
 * <p>Comme le lumineux, il fonctionne <b>en veilleuse sans carburant</b>
 * (effets réduits, jamais nuls) : un bloc muet à la pose se lit comme cassé.
 */
public class DarkBeaconBlockEntity extends BlockEntity {

    /** réserve de combustible max (items). */
    public static final int FUEL_CAP = 32;
    /** rayon de la nappe d'ombre (blocs). */
    public static final int RADIUS = 14;
    /** une pulsation toutes les 2 s. */
    public static final int PULSE_TICKS = 40;
    /** hostiles traités par pulsation (garde-fou serveur sur les grosses hordes). */
    public static final int MAX_VICTIMS = 24;
    /** 1 combustible par ~1 min de nappe ACTIVE (plus cher que le lumineux : il frappe tout le groupe). */
    public static final int BURN_TICKS_PER_FUEL = 1200;
    /** dégâts de flétrissure par pulsation, phare nourri. */
    public static final float PULSE_DAMAGE = 1.6f;
    /** dégâts par pulsation en veilleuse (sans carburant). */
    public static final float IDLE_DAMAGE = 0.6f;
    /** fraction du rayon au-delà de laquelle la nappe retient les fuyards. */
    public static final float TETHER_FROM = 0.55f;
    /** hauteur du cristal au-dessus du bloc (origine visuelle/scan). */
    public static final double CRYSTAL_Y = 3.6;

    private int fuel;
    /** ticks de drain accumulés depuis le dernier combustible consommé. */
    private int burn;
    /**
     * horloge LOCALE (non persistée) : désynchronise les phares entre eux pour
     * étaler la charge serveur au lieu de faire pulser tout le monde au même tick.
     * (Note : {@code world.getTime()} marche aussi en monde-radeau, ce n'est pas
     * un contournement de bug.)
     */
    private int clock;
    /** nombre d'hostiles pris dans la nappe à la dernière pulsation (synchronisé client). */
    private int victims;

    /**
     * plafond de vie par entité tant qu'elle est dans la nappe : c'est ÇA
     * l'anti-régénération. La map ne vit qu'en mémoire (les mobs qui sortent ou
     * meurent sont purgés à chaque pulsation), aucune persistance nécessaire.
     */
    private final Map<Integer, Float> healthCap = new HashMap<>();

    public DarkBeaconBlockEntity(BlockPos pos, BlockState state) {
        super(HarborNewItems.DARK_BEACON_BE, pos, state);
    }

    public int fuel() { return fuel; }
    public boolean lit() { return fuel > 0; }
    /** nombre de victimes pour le BER (intensité de la nappe). */
    public int victims() { return victims; }

    /** ajoute du combustible, renvoie le nombre réellement accepté. */
    public int addFuel(int n) {
        int accepted = Math.min(n, FUEL_CAP - fuel);
        if (accepted > 0) { fuel += accepted; markDirty(); sync(); }
        return accepted;
    }

    private Vec3d corePos() {
        return new Vec3d(pos.getX() + 0.5, pos.getY() + CRYSTAL_Y, pos.getZ() + 0.5);
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;
        clock++;
        if (clock % PULSE_TICKS != 0) return;

        boolean fed = fuel > 0;
        Vec3d center = new Vec3d(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        Box box = Box.of(center, RADIUS * 2.0, RADIUS * 2.0, RADIUS * 2.0);
        double r2 = (double) RADIUS * RADIUS;

        float damage = fed ? PULSE_DAMAGE : IDLE_DAMAGE;
        int slowAmp = fed ? 1 : 0;
        double pull = fed ? 0.085 : 0.030;

        Set<Integer> seen = new HashSet<>();
        int hit = 0;
        for (HostileEntity mob : world.getEntitiesByClass(HostileEntity.class, box,
                e -> e.isAlive() && !e.isRemoved())) {
            if (hit >= MAX_VICTIMS) break;
            if (mob.squaredDistanceTo(center) > r2) continue;
            hit++;
            seen.add(mob.getId());
            afflict(world, mob, center, damage, slowAmp, fed, pull);
        }
        // purge : un mob sorti de la nappe (ou mort) redevient soignable
        healthCap.keySet().removeIf(id -> !seen.contains(id));

        if (victims != hit) {
            victims = hit;
            markDirty();
            sync();                                   // le BER ajuste l'intensité du halo
        }

        // ambiance : brume sombre au sol, même sans victime (le bloc n'est jamais muet)
        ambient(world, fed, hit);

        // combustible : consommé UNIQUEMENT quand la nappe travaille vraiment.
        // En veilleuse (fuel == 0) il n'y a rien à brûler : le phare draine
        // faiblement mais indéfiniment, il ne s'éteint jamais complètement.
        if (fed && hit > 0) {
            burn += PULSE_TICKS;
            if (burn >= BURN_TICKS_PER_FUEL) {
                burn = 0;
                fuel = Math.max(0, fuel - 1);
                markDirty();
                sync();
            }
        }
    }

    /** applique la nappe à UN hostile : drain, contrôle, anti-soin, anti-fuite. */
    private void afflict(ServerWorld world, LivingEntity mob, Vec3d center,
                         float damage, int slowAmp, boolean fed, double pull) {
        // ── 1. anti-régénération : on rabat la vie sur le minimum déjà atteint.
        //    Fait AVANT les dégâts pour annuler tout soin encaissé depuis la
        //    dernière pulsation (régen naturelle, potion, absorption…).
        Float cap = healthCap.get(mob.getId());
        if (cap != null && mob.getHealth() > cap) mob.setHealth(cap);
        mob.removeStatusEffect(StatusEffects.REGENERATION);
        if (mob.getAbsorptionAmount() > 0f) mob.setAbsorptionAmount(0f);

        // ── 2. drain : dégâts de flétrissure, faibles mais sur TOUT le monde.
        //    On passe par la source wither (pas de feu, pas de knockback fort).
        mob.damage(world.getDamageSources().wither(), damage);

        // ── 3. contrôle : ralentissement + affaiblissement, renouvelés à chaque
        //    pulsation (durée 3 s > intervalle 2 s → jamais de trou).
        mob.addStatusEffect(new StatusEffectInstance(
                StatusEffects.SLOWNESS, 60, slowAmp, true, false, true));
        mob.addStatusEffect(new StatusEffectInstance(
                StatusEffects.WEAKNESS, 60, fed ? 1 : 0, true, false, true));

        // ── 4. nouveau plafond de vie (jamais remonté tant qu'il reste dedans)
        healthCap.put(mob.getId(), Math.min(cap == null ? Float.MAX_VALUE : cap, mob.getHealth()));

        // ── 5. anti-fuite : au bord de la nappe, l'ombre le ramène vers le phare
        Vec3d toCenter = center.subtract(mob.getX(), mob.getY(), mob.getZ());
        double dist = toCenter.length();
        if (dist > RADIUS * TETHER_FROM && dist > 0.5) {
            Vec3d n = toCenter.multiply(1.0 / dist);
            mob.setVelocity(mob.getVelocity().add(n.x * pull, 0, n.z * pull));
            mob.velocityModified = true;
        }

        world.spawnParticles(ParticleTypes.SQUID_INK,
                mob.getX(), mob.getBodyY(0.6), mob.getZ(), 3, 0.25, 0.35, 0.25, 0.005);
        world.spawnParticles(ParticleTypes.SMALL_FLAME,
                mob.getX(), mob.getBodyY(0.9), mob.getZ(), 1, 0.2, 0.2, 0.2, 0.0);
    }

    /** brume au sol + grondement sourd quand la nappe mord. */
    private void ambient(ServerWorld world, boolean fed, int hit) {
        int puffs = fed ? 12 : 4;
        for (int i = 0; i < puffs; i++) {
            double a = world.random.nextDouble() * Math.PI * 2;
            double d = Math.sqrt(world.random.nextDouble()) * RADIUS * (fed ? 1.0 : 0.5);
            world.spawnParticles(ParticleTypes.LARGE_SMOKE,
                    pos.getX() + 0.5 + Math.sin(a) * d, pos.getY() + 0.6,
                    pos.getZ() + 0.5 + Math.cos(a) * d, 1, 0.1, 0.05, 0.1, 0.0);
        }
        if (hit > 0 && clock % (PULSE_TICKS * 3) == 0) {
            world.playSound(null, pos, SoundEvents.BLOCK_SCULK_SHRIEKER_SHRIEK,
                    SoundCategory.BLOCKS, fed ? 0.55f : 0.28f, 0.6f);
        }
    }

    private void sync() {
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── persistance + synchro client (le BER lit Victims) ──────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Burn", burn);
        nbt.putInt("Victims", victims);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        fuel = Math.max(0, Math.min(FUEL_CAP, nbt.getInt("Fuel")));
        burn = Math.max(0, nbt.getInt("Burn"));
        victims = Math.max(0, nbt.getInt("Victims"));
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
