package gg.echelon.harbor.entity;

import net.minecraft.block.BlockState;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * Requin — VRAI prédateur. IA 100 % manuelle (pas de goals vanilla).
 *
 * <p>Quatre modes :</p>
 * <ul>
 *   <li><b>CHASSE</b> : un joueur qui NAGE (dans l'eau, pas sur un bateau) est
 *       repéré à {@link #DETECT_SWIM} blocs — {@link #DETECT_BLOOD} s'il saigne
 *       (a pris des dégâts récemment : l'odeur du sang). Le requin fonce,
 *       mord (7 ♥ + knockback), et entre en FRÉNÉSIE (+30 % vitesse, 5 s)
 *       après la première morsure. Il abandonne si la proie s'éloigne de plus
 *       de {@link #ABANDON_DIST} blocs du point d'aggro ou après
 *       {@link #ABANDON_TICKS} ticks sans toucher — la fuite vers le raft
 *       reste possible.</li>
 *   <li><b>RÔDE</b> : hors agression, il tourne lentement autour du joueur /
 *       raft occupé le plus proche (cercle de ~8-14 blocs), en SURFACE :
 *       l'aileron se voit.</li>
 *   <li><b>CROQUE-COQUE</b> : en rôdant, de temps en temps (cooldown
 *       {@link #RAFT_BITE_CD_MIN}-{@link #RAFT_BITE_CD_MAX} par requin +
 *       plafond global {@link #RAFT_BITE_GLOBAL_CD} par monde-radeau), il
 *       charge un bloc de BOIS en périphérie de la coque (2,5 s, tête hors de
 *       l'eau, alerte au propriétaire), puis CRUNCH : bloc cassé AVEC drop.
 *       Le frapper pendant la charge l'annule et le fait fuir 30 s.
 *       Garde-fous : jamais avant 30 min de jeu du joueur, jamais si la
 *       structure fait moins de {@link #RAFT_MIN_BLOCKS} blocs, jamais les
 *       blocs fonctionnels (tout sauf bois pur : liste blanche
 *       {@link #isEdibleBlock}). Toggle serveur :
 *       {@link #RAFT_BITE_ENABLED}.</li>
 *   <li><b>FUITE</b> : après interruption de charge, 30 s loin des joueurs.</li>
 * </ul>
 */
public class SharkEntity extends HostileEntity {

    // ── réglages serveur ────────────────────────────────────────────────
    /** TOGGLE : mettre à {@code false} pour désactiver le croquage de coque. */
    public static final boolean RAFT_BITE_ENABLED = true;

    /** portée de détection d'un nageur (blocs). */
    private static final double DETECT_SWIM = 24;
    /** portée si le nageur saigne (dégâts récents) — l'odeur du sang. */
    private static final double DETECT_BLOOD = 40;
    /** abandon : la proie s'est éloignée d'autant du point d'aggro. */
    private static final double ABANDON_DIST = 30;
    /** abandon : autant de ticks de poursuite sans réussir une morsure (15 s). */
    private static final int ABANDON_TICKS = 300;
    /** après un abandon : calme forcé avant de pouvoir ré-aggro (10 s). */
    private static final int CALM_TICKS = 200;
    /** frénésie post-morsure : +30 % de vitesse pendant 5 s. */
    private static final int FRENZY_TICKS = 100;
    private static final float FRENZY_MUL = 1.3f;

    /** cooldown de croquage PAR REQUIN : 60 à 120 s. */
    private static final int RAFT_BITE_CD_MIN = 1200;
    private static final int RAFT_BITE_CD_MAX = 2400;
    /** plafond GLOBAL : 1 bloc croqué max par monde(-radeau) toutes les 3 min. */
    private static final long RAFT_BITE_GLOBAL_CD = 3600;
    /** durée de la charge sur le bloc (2,5 s) — fenêtre d'interruption. */
    private static final int RAFT_CHARGE_TICKS = 50;
    /** grâce onboarding : aucun croquage avant 30 min de jeu (ticks vanilla). */
    private static final long GRACE_PLAY_TICKS = 30L * 60 * 20;
    /** taille minimale de la structure autour du bloc visé (≈ raft viable). */
    private static final int RAFT_MIN_BLOCKS = 30;
    /** fuite après interruption : 30 s. */
    private static final int FLEE_TICKS = 600;

    /** dernier croquage par monde (un monde-radeau = un raft). */
    private static final java.util.Map<RegistryKey<World>, Long> LAST_RAFT_BITE =
            new java.util.concurrent.ConcurrentHashMap<>();

    // ── état ────────────────────────────────────────────────────────────
    private double orbit = Math.random() * Math.PI * 2;
    private int lungeTimer = 0;
    private int biteCd = 0;
    private int frenzyTimer = 0;
    private int calmTimer = 0;
    private int fleeTimer = 0;
    private int bloodTimer = 0;
    private int pursuitTicks = 0;
    private Vec3d aggroOrigin = null;
    private int raftBiteCd = RAFT_BITE_CD_MIN + (int) (Math.random() * (RAFT_BITE_CD_MAX - RAFT_BITE_CD_MIN));
    private BlockPos biteBlock = null;
    private int biteCharge = 0;
    /** PERF : cible et hardiesse rafraîchies 1 tick sur 5 (cf. tick()). */
    private PlayerEntity cachedTarget;
    private float cachedRage;

    public SharkEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 12;
    }

    @Override protected void initGoals() {}   // IA 100 % manuelle

    /** cuir de requin (armures sharkskin/wetsuit) + viande crue (cuisine). */
    @Override
    public void onDeath(net.minecraft.entity.damage.DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborArmor.SHARK_LEATHER, 1 + random.nextInt(2)));
            // viande de requin crue : ingrédient de cooked_shark_meat / sushi…
            dropStack(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborFoods.RAW_SHARK_MEAT, 1 + random.nextInt(2)));
        }
    }

    public static DefaultAttributeContainer.Builder createSharkAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 32)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.6)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.6);
    }

    @Override
    public void travel(Vec3d input) {
        if (isTouchingWater()) {
            move(MovementType.SELF, getVelocity());   // on gère tout nous-mêmes
        } else {
            super.travel(input);
        }
    }

    /** frapper le requin pendant sa charge sur la coque l'interrompt : fuite 30 s. */
    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient && biteBlock != null) {
            biteBlock = null;
            biteCharge = 0;
            fleeTimer = FLEE_TICKS;
            raftBiteCd = RAFT_BITE_CD_MIN + random.nextInt(RAFT_BITE_CD_MAX - RAFT_BITE_CD_MIN);
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_HURT,
                    SoundCategory.HOSTILE, 1f, 0.4f);
        }
        return hit;
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (!isTouchingWater()) {
            // BUG : travel() délègue déjà à super.travel() hors de l'eau, qui
            // applique la gravité vanilla ; ce -0.05 supplémentaire la doublait,
            // un requin échoué tombait deux fois trop vite.
            setVelocity(getVelocity().multiply(0.96));
            return;
        }

        // décomptes
        if (biteCd > 0) biteCd--;
        if (frenzyTimer > 0) frenzyTimer--;
        if (calmTimer > 0) calmTimer--;
        if (fleeTimer > 0) fleeTimer--;
        if (bloodTimer > 0) bloodTimer--;
        if (raftBiteCd > 0) raftBiteCd--;

        // PERF : getClosestPlayer() balaie tous les joueurs du monde. À 20 Hz,
        // multiplié par le nombre de requins (jusqu'à 3 par joueur), c'était le
        // plus gros consommateur de scans du mod. La cible est rafraîchie tous
        // les 5 ticks (0,25 s) : imperceptible, 5× moins de scans.
        if (this.age % 5 == 0 || cachedRage == 0f) {
            // NUITS VARIABLES : plus la nuit est noire, plus le requin est hardi
            // (charges plus fréquentes, cercle plus serré).
            cachedRage = gg.echelon.harbor.game.Nights.dangerMul(getWorld());
            cachedTarget = getWorld().getClosestPlayer(this, DETECT_BLOOD);
            // L'ODEUR DU SANG : un joueur blessé récemment reste « senti » 5 s.
            if (cachedTarget != null && cachedTarget.hurtTime > 0) bloodTimer = 100;
        }
        float rage = cachedRage;
        PlayerEntity target = cachedTarget;
        if (target != null && (!target.isAlive() || target.isRemoved()
                || target.isCreative() || target.isSpectator())) {
            target = null;
        }

        // errance / despawn si plus personne dans le coin
        if (target == null) {
            if (this.age % 100 == 0 && getWorld().getClosestPlayer(this, 64) == null) {
                discard();
                return;
            }
            orbit += 0.012;
            steer(new Vec3d(Math.cos(orbit), 0, Math.sin(orbit)), 0.10);
            faceVelocity();
            return;
        }

        // FUITE (charge interrompue) : il détale loin du joueur, 30 s
        if (fleeTimer > 0) {
            Vec3d away = getPos().subtract(target.getPos());
            if (away.lengthSquared() < 0.01) away = new Vec3d(1, 0, 0);
            steer(new Vec3d(away.x, -0.15, away.z), 0.34);
            faceVelocity();
            return;
        }

        // CHARGE SUR LA COQUE : tête hors de l'eau, droit sur le bloc
        if (biteBlock != null) {
            tickRaftCharge();
            faceVelocity();
            return;
        }

        // un nageur = dans l'eau, PAS sur un bateau/raft
        boolean swimmer = target.isTouchingWater() && !target.hasVehicle();
        double detect = bloodTimer > 0 ? DETECT_BLOOD : DETECT_SWIM;
        boolean canHunt = swimmer && calmTimer == 0 && squaredDistanceTo(target) < detect * detect;

        if (canHunt) {
            if (aggroOrigin == null) {          // début de traque : il FONCE
                aggroOrigin = target.getPos();
                pursuitTicks = 0;
                lungeTimer = 34;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 0.9f, 0.55f);
            }
            pursuitTicks++;
            // ABANDON : proie hors du périmètre d'aggro, ou 15 s sans toucher
            if (target.getPos().distanceTo(aggroOrigin) > ABANDON_DIST
                    || pursuitTicks > ABANDON_TICKS) {
                aggroOrigin = null;
                calmTimer = CALM_TICKS;
                lungeTimer = 0;
            } else {
                tickHunt(target, rage);
                faceVelocity();
                return;
            }
        } else {
            aggroOrigin = null;
        }

        // ── RÔDE : cercle lent en SURFACE autour du joueur / raft occupé ──
        orbit += 0.022 * rage;
        double ringR = 11.0 / Math.max(1f, rage * 0.85f);   // ~8-14 blocs (nuit : plus serré)
        double surfY = surfaceY(target);
        Vec3d ring = new Vec3d(target.getX() + Math.cos(orbit) * ringR,
                surfY - 0.6,                                 // l'aileron fend l'eau
                target.getZ() + Math.sin(orbit) * ringR);
        steer(ring.subtract(getPos()), 0.16);
        faceVelocity();

        // de temps en temps, le requin qui rôde CROQUE un bloc de la coque
        if (RAFT_BITE_ENABLED && raftBiteCd == 0 && this.age % 20 == 0) {
            tryStartRaftBite(target);
        }
    }

    // ── CHASSE ──────────────────────────────────────────────────────────
    private void tickHunt(PlayerEntity target, float rage) {
        float fmul = frenzyTimer > 0 ? FRENZY_MUL : 1f;
        if (lungeTimer > 0) {
            // CHARGE : droit sur la proie
            lungeTimer--;
            steer(target.getPos().add(0, -0.3, 0).subtract(getPos()), 0.52 * fmul);
        } else {
            // entre deux charges : cercle serré, prêt à repartir
            orbit += 0.038;
            double ringR = 6.5 / rage;                       // nuit d'encre : il colle
            Vec3d ring = target.getPos().add(Math.cos(orbit) * ringR, -1.0, Math.sin(orbit) * ringR);
            steer(ring.subtract(getPos()), 0.30 * fmul * (0.85f + 0.15f * rage));
            if (this.age % Math.max(40, (int) (110 / rage)) == 0
                    && getWorld().random.nextFloat() < 0.8f) {
                lungeTimer = 34;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 0.9f, 0.55f);
            }
        }

        // MORSURE au contact : dégâts sérieux + knockback + FRÉNÉSIE
        if (biteCd == 0 && squaredDistanceTo(target) < 3.4) {
            target.damage(getWorld().getDamageSources().mobAttack(this), 7f);
            Vec3d kb = target.getPos().subtract(getPos()).normalize();
            target.addVelocity(kb.x * 0.6, 0.3, kb.z * 0.6);
            target.velocityModified = true;
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FOX_BITE,
                    SoundCategory.HOSTILE, 1f, 0.6f);
            biteCd = 55;
            lungeTimer = 0;
            frenzyTimer = FRENZY_TICKS;   // le goût du sang : +30 % pendant 5 s
            pursuitTicks = 0;             // une touche relance la poursuite
            orbit += Math.PI * 0.8;       // repart tourner de l'autre côté
        }
    }

    // ── CROQUE-COQUE ────────────────────────────────────────────────────

    /** cherche un bloc de coque croquable ; si trouvé, démarre la charge. */
    private void tryStartRaftBite(PlayerEntity near) {
        ServerWorld world = (ServerWorld) getWorld();

        // plafond global : 1 bloc par monde(-radeau) toutes les 3 min
        long now = world.getTime();
        Long last = LAST_RAFT_BITE.get(world.getRegistryKey());
        if (last != null && now - last < RAFT_BITE_GLOBAL_CD) return;

        // grâce onboarding : pas de croquage avant 30 min de jeu du joueur
        if (near instanceof ServerPlayerEntity spl
                && spl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME))
                   < GRACE_PLAY_TICKS) {
            return;
        }

        BlockPos base = getBlockPos();
        for (int tries = 0; tries < 12; tries++) {
            int dx = random.nextInt(9) - 4, dy = random.nextInt(3) - 1, dz = random.nextInt(9) - 4;
            BlockPos p = base.add(dx, dy, dz);
            if (!isEdibleBlock(world, p)) continue;
            if (countStructure(world, p) < RAFT_MIN_BLOCKS) continue;   // trop petit : on épargne

            biteBlock = p.toImmutable();
            biteCharge = RAFT_CHARGE_TICKS;
            LAST_RAFT_BITE.put(world.getRegistryKey(), now);   // réservé dès la charge
            // ALERTE au propriétaire : fenêtre pour l'interrompre
            PlayerEntity owner = world.getClosestPlayer(p.getX(), p.getY(), p.getZ(), 32, false);
            if (owner != null) {
                owner.sendMessage(net.minecraft.text.Text.literal(
                        "§c🦈 Un requin s'attaque à ta coque !"), true);
                world.playSound(null, owner.getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 1.2f, 0.4f);
            }
            return;
        }
        raftBiteCd = 200;   // rien trouvé : on retente dans 10 s, pas à chaque tick
    }

    /** charge en cours : il nage vers le bloc, tête hors de l'eau, puis CRUNCH. */
    private void tickRaftCharge() {
        ServerWorld world = (ServerWorld) getWorld();
        // le bloc a disparu (réparé/cassé) entre-temps → on laisse tomber
        if (!isEdibleBlock(world, biteBlock)) {
            biteBlock = null;
            raftBiteCd = RAFT_BITE_CD_MIN + random.nextInt(RAFT_BITE_CD_MAX - RAFT_BITE_CD_MIN);
            return;
        }
        Vec3d aim = Vec3d.ofCenter(biteBlock).add(0, 0.3, 0);   // tête HORS de l'eau
        steer(aim.subtract(getPos()), 0.24);
        if (--biteCharge > 0 && squaredDistanceTo(aim.x, aim.y, aim.z) > 2.2) return;

        // CRUNCH : bois cassé + éclats + drop récupérable à l'eau
        BlockPos p = biteBlock;
        BlockState state = world.getBlockState(p);
        biteBlock = null;
        raftBiteCd = RAFT_BITE_CD_MIN + random.nextInt(RAFT_BITE_CD_MAX - RAFT_BITE_CD_MIN);
        world.breakBlock(p, true, this);   // drop : jamais de perte sèche
        world.syncWorldEvent(net.minecraft.world.WorldEvents.BLOCK_BROKEN, p,
                net.minecraft.block.Block.getRawIdFromState(state));   // éclats de bois
        world.playSound(null, p, SoundEvents.ENTITY_FOX_BITE, SoundCategory.HOSTILE, 1.2f, 0.5f);
        world.playSound(null, p, SoundEvents.ENTITY_GENERIC_SPLASH, SoundCategory.HOSTILE, 1f, 0.7f);
        world.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH,
                p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 25, 0.6, 0.4, 0.6, 0.15);
        PlayerEntity owner = world.getClosestPlayer(p.getX(), p.getY(), p.getZ(), 32, false);
        if (owner != null) {
            owner.sendMessage(net.minecraft.text.Text.literal(
                    "§c🦈 CRUNCH ! Un requin a croqué ta coque !"), true);
        }
        // il repart : petit recul pour la lisibilité
        Vec3d away = getPos().subtract(Vec3d.ofCenter(p)).normalize();
        setVelocity(away.x * 0.5, -0.2, away.z * 0.5);
    }

    /**
     * LISTE BLANCHE : uniquement du bois « de coque » (planches, rondins,
     * dalles/escaliers/barrières en bois). Exclut d'office coffres, lit,
     * machines et tout bloc fonctionnel du mod : rien de tout ça n'est dans
     * ces tags, et tout bloc à BlockEntity est refusé par sécurité.
     * Le bloc doit toucher l'eau ET être en PÉRIPHÉRIE (≥ 2 côtés horizontaux
     * non pleins) — jamais le cœur du raft, le trou reste réparable.
     */
    private static boolean isEdibleBlock(ServerWorld world, BlockPos p) {
        BlockState state = world.getBlockState(p);
        if (state.isAir()) return false;
        boolean wood = state.isIn(BlockTags.PLANKS) || state.isIn(BlockTags.LOGS)
                || state.isIn(BlockTags.WOODEN_SLABS) || state.isIn(BlockTags.WOODEN_STAIRS)
                || state.isIn(BlockTags.WOODEN_FENCES);
        if (!wood) return false;
        if (world.getBlockEntity(p) != null) return false;   // jamais coffres/machines
        boolean touchesWater = false;
        int openSides = 0;
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos n = p.offset(d);
            if (world.getFluidState(n).isIn(FluidTags.WATER)) { touchesWater = true; openSides++; }
            else if (!world.getBlockState(n).isSolidBlock(world, n)) openSides++;
        }
        return touchesWater && openSides >= 2;
    }

    /** taille approx. de la structure : blocs solides dans un cube 11×5×11. */
    private static int countStructure(ServerWorld world, BlockPos center) {
        int n = 0;
        var m = new BlockPos.Mutable();
        for (int dx = -5; dx <= 5; dx++)
            for (int dy = -2; dy <= 2; dy++)
                for (int dz = -5; dz <= 5; dz++) {
                    m.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    BlockState s = world.getBlockState(m);
                    if (!s.isAir() && s.getFluidState().isEmpty()) n++;
                }
        return n;
    }

    // ── utilitaires nage ────────────────────────────────────────────────

    /** lissage de trajectoire (le même que l'ancien tick, factorisé). */
    private void steer(Vec3d desired, double speed) {
        if (desired.lengthSquared() < 0.01) return;
        Vec3d v = desired.normalize().multiply(speed);
        setVelocity(getVelocity().multiply(0.72).add(v.multiply(0.28)));
    }

    /** orientation dans le sens de la nage. */
    private void faceVelocity() {
        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.03) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw); this.bodyYaw = yaw; this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }
    }

    /** y de la surface (mondes-mer Harbor : niveau fixe ; sinon autour de l'ancre). */
    private double surfaceY(PlayerEntity anchor) {
        if (getWorld() instanceof ServerWorld sw && gg.echelon.harbor.game.Rafts.isSeaWorld(sw)) {
            return gg.echelon.harbor.game.Rafts.seaSurfaceY(sw);
        }
        return anchor.getEyeY() - 1.0;
    }

    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_DOLPHIN_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_DOLPHIN_DEATH; }
    @Override public float getSoundPitch() { return 0.55f; }
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        // un requin ne se noie pas
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
