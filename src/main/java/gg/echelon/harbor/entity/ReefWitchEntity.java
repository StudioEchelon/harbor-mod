package gg.echelon.harbor.entity;

import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.ai.goal.FleeEntityGoal;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.RevengeGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.goal.WanderAroundFarGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.PotionEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.potion.Potions;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

/**
 * SORCIÈRE DES RÉCIFS — le mob « support » du bestiaire mort-vivant. Elle ne se
 * bat pas : elle FUIT dès qu'on l'approche à moins de {@link #FLEE_RANGE} blocs,
 * arrose de potions de poison à distance, et surtout INVOQUE des
 * {@link CrewSkeletonEntity} par vagues de 2 à 3.
 *
 * <p>CAP D'INVOCATION ({@link #MINION_CAP}) : le comptage se fait sur les
 * sbires portant SON id ({@code summonedBy}), pas sur tous les squelettes du
 * coin. Sans ça, deux sorcières côte à côte se bloqueraient mutuellement (ou,
 * pire, chacune ignorerait la meute de l'autre et on se retrouverait à 12
 * squelettes). Les sbires ont aussi une durée de vie
 * ({@link #MINION_LIFE}) : tuer la meute n'est pas obligatoire, elle s'éteint.</p>
 */
public class ReefWitchEntity extends HostileEntity {

    /** distance à laquelle elle décroche. */
    private static final float FLEE_RANGE = 9f;
    /** cadence de jet de potion. */
    private static final int POTION_CD = 70;
    /** cadence d'invocation (~20 s). */
    private static final int SUMMON_CD = 400;
    /** plafond de sbires vivants issus de CETTE sorcière. */
    private static final int MINION_CAP = 6;
    /** durée de vie d'un sbire (~90 s) — la meute s'éteint toute seule. */
    private static final int MINION_LIFE = 1800;

    private int potionCd = 40;
    private int summonCd = 120;

    public ReefWitchEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 14;
        // cf. SeaArcherEntity : navigation amphibie + contrôle de nage assorti,
        // sinon elle path dans l'eau et coule au lieu de fuir.
        this.moveControl = new net.minecraft.entity.ai.control.AquaticMoveControl(this, 85, 10, 0.12f, 0.6f, true);
        this.setPathfindingPenalty(net.minecraft.entity.ai.pathing.PathNodeType.WATER, 0.0f);
    }

    public static DefaultAttributeContainer.Builder createReefWitchAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 26)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.28)
                .add(EntityAttributes.GENERIC_ARMOR, 2)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32)
                .add(EntityAttributes.GENERIC_WATER_MOVEMENT_EFFICIENCY, 0.7);
    }

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        // elle décroche AVANT de pouvoir être frappée : priorité haute
        this.goalSelector.add(1, new FleeEntityGoal<>(this, PlayerEntity.class, FLEE_RANGE, 1.0, 1.4));
        this.goalSelector.add(5, new WanderAroundFarGoal(this, 0.8));
        this.goalSelector.add(6, new LookAtEntityGoal(this, PlayerEntity.class, 20f));
        this.goalSelector.add(6, new LookAroundGoal(this));
        this.targetSelector.add(1, new RevengeGoal(this));
        this.targetSelector.add(2, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
    }

    @Override
    protected net.minecraft.entity.ai.pathing.EntityNavigation createNavigation(World world) {
        return new net.minecraft.entity.ai.pathing.AmphibiousSwimNavigation(this, world);
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        if (potionCd > 0) potionCd--;
        if (summonCd > 0) summonCd--;

        if (this.age % 10 == 0) {
            world.spawnParticles(ParticleTypes.WITCH, getX(), getY() + 1.5, getZ(), 2, 0.3, 0.3, 0.3, 0.0);
        }

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) return;
        double d2 = squaredDistanceTo(target);

        // ── potion de poison : 4 → 16 blocs ────────────────────────────
        if (potionCd == 0 && d2 > 16 && d2 < 16 * 16 && getVisibilityCache().canSee(target)) {
            potionCd = POTION_CD;
            throwPoison(target);
        }

        // ── vague de squelettes ────────────────────────────────────────
        if (summonCd == 0 && d2 < 32 * 32) {
            summonCd = SUMMON_CD;
            summonWave(world, 2 + random.nextInt(2));
        }
    }

    private void throwPoison(LivingEntity target) {
        PotionEntity flask = new PotionEntity(getWorld(), this);
        flask.setItem(PotionContentsComponent.createStack(Items.SPLASH_POTION, Potions.POISON));
        double dx = target.getX() - getX();
        double dz = target.getZ() - getZ();
        double dy = target.getBodyY(0.3) - getY();
        double flat = Math.sqrt(dx * dx + dz * dz);
        flask.setVelocity(dx, dy + flat * 0.2, dz, 0.75f, 8.0f);
        getWorld().spawnEntity(flask);
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_WITCH_THROW,
                SoundCategory.HOSTILE, 1f, 0.8f);
    }

    /**
     * Invoque une vague de squelettes d'équipage.
     * PUBLIC et sans dépendance au spawner : la lune de sang
     * ({@code game/OceanEvents}) peut déclencher des vagues à la demande.
     */
    public void summonWave(ServerWorld world, int count) {
        int alive = world.getEntitiesByClass(CrewSkeletonEntity.class,
                getBoundingBox().expand(48), s -> s.isAlive() && s.summonedBy() == getId()).size();
        int room = MINION_CAP - alive;
        if (room <= 0) return;
        count = Math.min(count, room);

        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_EVOKER_PREPARE_SUMMON,
                SoundCategory.HOSTILE, 1.2f, 1.2f);
        for (int i = 0; i < count; i++) {
            double a = random.nextDouble() * Math.PI * 2;
            double r = 1.5 + random.nextDouble() * 2.5;
            double x = getX() + Math.cos(a) * r, z = getZ() + Math.sin(a) * r;
            CrewSkeletonEntity minion = gg.echelon.harbor.HarborUndead.CREW_SKELETON.create(world);
            if (minion == null) continue;
            minion.refreshPositionAndAngles(x, getY(), z, random.nextFloat() * 360f, 0);
            minion.markSummoned(getId(), MINION_LIFE);
            minion.setTarget(getTarget());
            // la sorcière elle-même porte le tag de l'événement qui l'a fait spawner
            // (RaftSiege/PirateRaid) : on le reproduit sur ses sbires, sinon aliveNear()
            // ne les compte pas dans MOB_CAP.
            if (getCommandTags().contains(gg.echelon.harbor.game.RaftSiege.SIEGE_TAG)) {
                minion.addCommandTag(gg.echelon.harbor.game.RaftSiege.SIEGE_TAG);
            }
            if (getCommandTags().contains(gg.echelon.harbor.game.PirateRaid.RAID_TAG)) {
                minion.addCommandTag(gg.echelon.harbor.game.PirateRaid.RAID_TAG);
            }
            world.spawnEntity(minion);
            world.spawnParticles(ParticleTypes.SOUL, x, getY() + 0.5, z, 15, 0.3, 0.5, 0.3, 0.03);
        }
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN)
                || source.isOf(DamageTypes.MAGIC)      // ses propres potions ne la touchent pas
                || super.isInvulnerableTo(source);
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        dropStack(new ItemStack(Items.GLASS_BOTTLE, 1 + random.nextInt(2)));
        dropStack(new ItemStack(Items.SPIDER_EYE, random.nextInt(2)));
        if (random.nextFloat() < 0.25f) dropStack(new ItemStack(Items.PRISMARINE_CRYSTALS, 1 + random.nextInt(2)));
        // SEULE source « mob » de la lanterne : sinon craft cher (voir la recette)
        if (random.nextFloat() < 0.04f) {
            dropStack(new ItemStack(gg.echelon.harbor.HarborUndead.NECROMANCER_LANTERN));
        }
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 22);
        }
    }

    @Override protected net.minecraft.sound.SoundEvent getAmbientSound() { return SoundEvents.ENTITY_WITCH_AMBIENT; }
    @Override protected net.minecraft.sound.SoundEvent getHurtSound(DamageSource s) { return SoundEvents.ENTITY_WITCH_HURT; }
    @Override protected net.minecraft.sound.SoundEvent getDeathSound() { return SoundEvents.ENTITY_WITCH_DEATH; }
    @Override public float getSoundPitch() { return 0.75f; }
}
