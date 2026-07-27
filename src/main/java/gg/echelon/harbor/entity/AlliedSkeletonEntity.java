package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.RevengeGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.SkeletonEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.UUID;

/**
 * SQUELETTE ALLIÉ — invoqué par la {@code NecromancerLanternItem}. Il combat
 * POUR le joueur : il prend pour cible ses agresseurs et les hostiles autour de
 * lui, ne s'en prend JAMAIS à son invocateur, et s'éteint tout seul au bout de
 * {@link #DEFAULT_LIFE} ticks dans un souffle d'âmes.
 *
 * <p>Trois verrous plutôt qu'un, parce qu'un allié qui se retourne contre son
 * joueur est le pire bug possible ici :</p>
 * <ol>
 *   <li>{@link #initGoals()} n'installe AUCUN {@code ActiveTargetGoal} sur les
 *       joueurs (contrairement au squelette vanilla) ;</li>
 *   <li>{@link #canTarget} refuse l'invocateur ;</li>
 *   <li>{@link #setTarget} filtre une dernière fois — c'est le point d'entrée
 *       qu'utilisent {@link RevengeGoal} et le code externe.</li>
 * </ol>
 */
public class AlliedSkeletonEntity extends SkeletonEntity {

    /** durée de vie par défaut : ~60 s. */
    public static final int DEFAULT_LIFE = 1200;
    /** au-delà, il rejoint son invocateur au lieu de traîner. */
    private static final double FOLLOW_RANGE = 9.0;
    /** au-delà, il se téléporte (pattern loup vanilla). */
    private static final double TELEPORT_RANGE = 26.0;

    private UUID ownerId;
    private int life = DEFAULT_LIFE;

    public AlliedSkeletonEntity(EntityType<? extends SkeletonEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 0;
        if (!world.isClient) {
            equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            setEquipmentDropChance(EquipmentSlot.MAINHAND, 0f);
            setCanPickUpLoot(false);
        }
    }

    public static DefaultAttributeContainer.Builder createAlliedSkeletonAttributes() {
        return SkeletonEntity.createAbstractSkeletonAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 20)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.30)
                .add(EntityAttributes.GENERIC_ARMOR, 2)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 24);
    }

    public void setOwner(PlayerEntity owner, int lifeTicks) {
        this.ownerId = owner.getUuid();
        this.life = lifeTicks;
    }

    public UUID ownerId() { return ownerId; }

    private PlayerEntity owner() {
        return ownerId == null ? null : getWorld().getPlayerByUuid(ownerId);
    }

    // ── verrou 1 : aucun but de ciblage sur les joueurs ────────────────
    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        this.goalSelector.add(6, new LookAtEntityGoal(this, PlayerEntity.class, 8f));
        this.goalSelector.add(6, new LookAroundGoal(this));
        this.targetSelector.add(1, new RevengeGoal(this));
        // le reste du ciblage est manuel (voir retarget) : on veut la liste
        // exacte des ennemis du joueur, pas « le premier joueur qui passe ».
    }

    // ── verrou 2 ──────────────────────────────────────────────────────
    @Override
    public boolean canTarget(LivingEntity target) {
        if (isOwner(target)) return false;
        if (target instanceof AlliedSkeletonEntity) return false;
        return super.canTarget(target);
    }

    // ── verrou 3 : dernier filet, y compris pour RevengeGoal ───────────
    @Override
    public void setTarget(LivingEntity target) {
        if (isOwner(target) || target instanceof AlliedSkeletonEntity) return;
        super.setTarget(target);
    }

    private boolean isOwner(LivingEntity e) {
        return e != null && ownerId != null && ownerId.equals(e.getUuid());
    }

    /** invoqué par une âme : le soleil ne le consume pas (il ne dure qu'une minute). */
    @Override public boolean isAffectedByDaylight() { return false; }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        if (isOwner(source.getAttacker() instanceof LivingEntity le ? le : null)) return true;   // pas de tir ami
        return source.isOf(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        // aura d'âmes : on distingue l'allié d'un squelette hostile au premier coup d'œil
        if (this.age % 4 == 0) {
            world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME,
                    getX(), getY() + 1.1, getZ(), 1, 0.25, 0.4, 0.25, 0.0);
        }

        // ── fin de vie ─────────────────────────────────────────────────
        if (--life <= 0) {
            world.spawnParticles(ParticleTypes.SOUL, getX(), getY() + 0.8, getZ(), 25, 0.3, 0.6, 0.3, 0.05);
            world.playSound(null, getBlockPos(), net.minecraft.sound.SoundEvents.PARTICLE_SOUL_ESCAPE.value(),
                    net.minecraft.sound.SoundCategory.HOSTILE, 0.8f, 1.2f);
            discard();
            return;
        }

        PlayerEntity owner = owner();
        if (owner == null || !owner.isAlive() || owner.getWorld() != world) {
            if (this.age % 40 == 0 && life > 40) life = 40;   // l'invocateur est parti : extinction douce
            return;
        }

        if (this.age % 10 == 0) retarget(world, owner);
        follow(owner);
    }

    /** cible les agresseurs de l'invocateur, sinon l'hostile le plus proche de lui. */
    private void retarget(ServerWorld world, PlayerEntity owner) {
        LivingEntity cur = getTarget();
        if (cur != null && cur.isAlive() && !isOwner(cur) && squaredDistanceTo(cur) < 32 * 32) return;

        LivingEntity pick = owner.getAttacker();
        if (pick == null || !pick.isAlive() || isOwner(pick)) pick = owner.getAttacking();
        if (pick == null || !pick.isAlive() || isOwner(pick)) {
            double best = Double.MAX_VALUE;
            pick = null;
            for (HostileEntity h : world.getEntitiesByClass(HostileEntity.class,
                    owner.getBoundingBox().expand(14),
                    e -> e.isAlive() && !(e instanceof AlliedSkeletonEntity))) {
                double d = squaredDistanceTo(h);
                if (d < best) { best = d; pick = h; }
            }
        }
        setTarget(pick != null && pick.isAlive() ? pick : null);
    }

    /** reste dans les pattes de son invocateur quand il n'a rien à tuer. */
    private void follow(PlayerEntity owner) {
        double d2 = squaredDistanceTo(owner);
        if (d2 > TELEPORT_RANGE * TELEPORT_RANGE) {
            Vec3d p = owner.getPos();
            refreshPositionAndAngles(p.x + (random.nextDouble() - 0.5) * 2, p.y,
                    p.z + (random.nextDouble() - 0.5) * 2, getYaw(), getPitch());
            getNavigation().stop();
            return;
        }
        if (getTarget() == null && d2 > FOLLOW_RANGE * FOLLOW_RANGE && getNavigation().isIdle()) {
            getNavigation().startMovingTo(owner, 1.15);
        }
    }

    /** un allié ne laisse rien derrière lui : ni butin, ni XP. */
    @Override
    protected void dropLoot(DamageSource source, boolean causedByPlayer) {}

    @Override
    public void writeCustomDataToNbt(NbtCompound nbt) {
        super.writeCustomDataToNbt(nbt);
        if (ownerId != null) nbt.putUuid("HarborOwner", ownerId);
        nbt.putInt("HarborLife", life);
    }

    @Override
    public void readCustomDataFromNbt(NbtCompound nbt) {
        super.readCustomDataFromNbt(nbt);
        if (nbt.containsUuid("HarborOwner")) ownerId = nbt.getUuid("HarborOwner");
        if (nbt.contains("HarborLife")) life = nbt.getInt("HarborLife");
    }
}
