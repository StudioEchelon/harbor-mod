package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import gg.echelon.harbor.game.AbyssMark;
import net.minecraft.entity.Entity;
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
public class DarkBeaconBlockEntity extends BlockEntity
        implements gg.echelon.harbor.screen.UtilityMachine {

    /** réserve de combustible max (items). */
    public static final int FUEL_CAP = 32;
    /** portée de verrouillage (blocs) — identique au phare lumineux. */
    public static final int RANGE = 20;
    /** rayon de la brume d'ambiance au sol : PAS la portée. Un halo de 14 blocs
     *  mentirait sur un phare devenu mono-cible. */
    public static final int AMBIENT_RADIUS = 5;
    /** 1 combustible par ~2 min de rayon ACTIF — aligné sur le lumineux. */
    public static final int BURN_TICKS_PER_FUEL = 2400;
    /** dégâts de flétrissure par seconde, phare nourri (symétrique du lumineux). */
    public static final float TICK_DAMAGE = 2.0f;
    /** part des dégâts conservée en veilleuse : 50 %, jamais 0. */
    public static final float IDLE_FACTOR = 0.5f;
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
    /** id d'entité de la cible verrouillée, -1 si aucune (synchronisé client). */
    private int targetId = -1;

    /**
     * plafond de vie de la cible courante : c'est ÇA l'anti-régénération. Un seul
     * champ depuis le passage en mono-cible, remis à {@code null} au changement de
     * cible. Ne vit qu'en mémoire, aucune persistance nécessaire.
     */
    private Float healthCap;

    public DarkBeaconBlockEntity(BlockPos pos, BlockState state) {
        super(HarborNewItems.DARK_BEACON_BE, pos, state);
    }

    public int fuel() { return fuel; }
    public boolean lit() { return fuel > 0; }
    /** une cible est-elle verrouillée ? (le BER dessine le rayon). */
    public boolean hasTarget() { return targetId >= 0; }
    /** id de la cible, résolu client par getEntityById pour tracer le rayon. */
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
        return gg.echelon.harbor.screen.UtilityKind.DARK_BEACON;
    }

    /** {réserve, cap, rayon actif, cible marquée, portée} + halo en 5. */
    private final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> fuel;
                case 1 -> FUEL_CAP;
                case 2 -> lit() ? 1 : 0;
                case 3 -> hasTarget() ? 1 : 0;
                case 4 -> RANGE;
                case 5 -> AMBIENT_RADIUS;
                default -> 0;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return gg.echelon.harbor.screen.UtilityKind.PROPS; }
    };

    @Override public net.minecraft.screen.PropertyDelegate utilityProps() { return props; }

    private Vec3d corePos() {
        return new Vec3d(pos.getX() + 0.5, pos.getY() + CRYSTAL_Y, pos.getZ() + 0.5);
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;
        clock++;
        if (clock % 20 != 0) return;                  // gate 1×/s, comme le lumineux

        // re-scan / validation du verrou toutes les 2 s
        if (clock % 40 == 0) retarget(world);

        boolean fed = fuel > 0;
        ambient(world, fed);                          // le bloc n'est jamais muet

        LivingEntity target = resolveTarget(world);
        if (target == null) return;

        afflict(world, target, fed ? TICK_DAMAGE : TICK_DAMAGE * IDLE_FACTOR, fed);

        // combustible : consommé uniquement quand le rayon travaille vraiment.
        // En veilleuse (fuel == 0) il n'y a rien à brûler : le phare draine
        // faiblement mais indéfiniment, il ne s'éteint jamais complètement.
        if (fed) {
            burn += 20;
            if (burn >= BURN_TICKS_PER_FUEL) {
                burn = 0;
                fuel = Math.max(0, fuel - 1);
                markDirty();
                sync();
            }
        }
    }

    /** valide le verrou courant, sinon accroche l'hostile le plus proche. */
    private void retarget(ServerWorld world) {
        Vec3d origin = corePos();
        if (resolveTarget(world) != null) return;     // verrou encore bon : on le garde

        Box box = Box.of(origin, RANGE * 2.0, RANGE * 2.0, RANGE * 2.0);
        HostileEntity best = null;
        double bestSq = (double) RANGE * RANGE;
        for (HostileEntity e : world.getEntitiesByClass(HostileEntity.class, box,
                e -> e.isAlive() && !e.isRemoved())) {
            double d = e.squaredDistanceTo(origin);
            if (d <= bestSq) { bestSq = d; best = e; }
        }
        if (best != null) {
            setTarget(best.getId());
            world.playSound(null, pos, SoundEvents.BLOCK_SCULK_SHRIEKER_SHRIEK,
                    SoundCategory.BLOCKS, 0.5f, 1.4f);
        } else if (targetId >= 0) {
            setTarget(-1);
        }
    }

    /** résout la cible verrouillée, ou {@code null} si elle n'est plus valide. */
    private LivingEntity resolveTarget(ServerWorld world) {
        if (targetId < 0) return null;
        Entity e = world.getEntityById(targetId);
        if (e instanceof LivingEntity le && le.isAlive() && !le.isRemoved()
                && le.squaredDistanceTo(corePos()) <= (double) RANGE * RANGE) {
            return le;
        }
        setTarget(-1);
        return null;
    }

    /** change la cible : le plafond de vie repart de zéro, et le client suit. */
    private void setTarget(int id) {
        if (targetId == id) return;
        targetId = id;
        healthCap = null;                             // nouvelle cible, nouveau plafond
        markDirty();
        sync();
    }

    /** applique le rayon d'ombre à la cible : anti-soin, drain, MARQUE, contrôle léger. */
    private void afflict(ServerWorld world, LivingEntity mob, float damage, boolean fed) {
        // ── 1. anti-régénération : on rabat la vie sur le minimum déjà atteint.
        //    Fait AVANT les dégâts pour annuler tout soin encaissé depuis la
        //    dernière seconde (régen naturelle, potion, absorption…).
        if (healthCap != null && mob.getHealth() > healthCap) mob.setHealth(healthCap);
        mob.removeStatusEffect(StatusEffects.REGENERATION);
        if (mob.getAbsorptionAmount() > 0f) mob.setAbsorptionAmount(0f);

        // ── 2. LA MARQUE DES ABYSSES : la cible subit +50 % de dégâts de TOUTES
        //    provenances. C'est la signature de cette tour — elle ne tue presque
        //    personne seule, elle rend tout le reste bien plus mortel.
        AbyssMark.mark(mob);

        // ── 3. drain : faible, via la source wither (pas de feu, pas de knockback).
        //    Encapsulé pour que la marque n'amplifie PAS notre propre rayon :
        //    sans ce garde, l'ombre s'auto-boosterait et deviendrait le meilleur
        //    DPS du jeu — exactement l'inverse du design voulu.
        AbyssMark.withoutAmplification(() ->
                mob.damage(world.getDamageSources().wither(), damage));

        // ── 4. contrôle léger, renouvelé chaque seconde (durée 3 s → pas de trou)
        mob.addStatusEffect(new StatusEffectInstance(
                StatusEffects.WEAKNESS, 60, fed ? 1 : 0, true, false, true));

        // ── 5. nouveau plafond de vie (jamais remonté tant qu'elle est visée)
        healthCap = Math.min(healthCap == null ? Float.MAX_VALUE : healthCap, mob.getHealth());

        world.spawnParticles(ParticleTypes.SQUID_INK,
                mob.getX(), mob.getBodyY(0.6), mob.getZ(), 3, 0.25, 0.35, 0.25, 0.005);
        world.spawnParticles(ParticleTypes.SCULK_SOUL,
                mob.getX(), mob.getBodyY(0.9), mob.getZ(), 2, 0.2, 0.2, 0.2, 0.0);
    }

    /** brume basse autour du bloc — ambiance seulement, PAS une zone d'effet. */
    private void ambient(ServerWorld world, boolean fed) {
        int puffs = fed ? 4 : 2;
        for (int i = 0; i < puffs; i++) {
            double a = world.random.nextDouble() * Math.PI * 2;
            double d = Math.sqrt(world.random.nextDouble()) * AMBIENT_RADIUS;
            world.spawnParticles(ParticleTypes.LARGE_SMOKE,
                    pos.getX() + 0.5 + Math.sin(a) * d, pos.getY() + 0.6,
                    pos.getZ() + 0.5 + Math.cos(a) * d, 1, 0.1, 0.05, 0.1, 0.0);
        }
    }

    private void sync() {
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── persistance + synchro client (le BER lit TargetId pour tracer le rayon) ──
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
