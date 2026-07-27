package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.ai.goal.EscapeSunlightGoal;
import net.minecraft.entity.ai.goal.FleeEntityGoal;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.RevengeGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.goal.WanderAroundFarGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.SkeletonEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

/**
 * SQUELETTE CANONNIER — l'artilleur de l'épave. Il ne charge JAMAIS : il garde
 * ses distances (fuite si on l'approche à moins de 7 blocs) et lâche un
 * {@link UndeadCannonballEntity} en cloche toutes les ~6 s.
 *
 * <p>Le tir est <b>téléphoné</b> : {@link #TELEGRAPH} ticks de mèche (étincelles
 * + sifflement + il se fige) avant le départ du coup. Sans ce préavis, un mob
 * qui envoie 7 dégâts de zone à 24 blocs est juste injuste ; avec, c'est une
 * fenêtre de fuite ou de contre-attaque.</p>
 *
 * <p>Conçu pour être réutilisé tel quel par le futur RAID PIRATE : rien ici ne
 * dépend du spawner, {@code fireAt()} est public.</p>
 */
public class CannoneerSkeletonEntity extends SkeletonEntity {

    /** portée de tir (blocs). */
    private static final double RANGE = 24.0;
    /** distance minimale : plus près, il recule au lieu de tirer. */
    private static final double MIN_RANGE = 6.0;
    /** durée de la mèche avant le départ du coup. */
    private static final int TELEGRAPH = 28;
    /** cadence : ~6 s entre deux boulets. */
    private static final int COOLDOWN = 120;

    private int cooldown = 40;
    /** > 0 = mèche allumée, décompte jusqu'au tir. */
    private int fuse = 0;

    public CannoneerSkeletonEntity(EntityType<? extends SkeletonEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 12;
        if (!world.isClient) {
            equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.FIRE_CHARGE));
            setEquipmentDropChance(EquipmentSlot.MAINHAND, 0f);
            setCanPickUpLoot(false);
        }
    }

    public static DefaultAttributeContainer.Builder createCannoneerAttributes() {
        return SkeletonEntity.createAbstractSkeletonAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 28)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.21)
                .add(EntityAttributes.GENERIC_ARMOR, 5)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32);
    }

    /**
     * NE PAS appeler l'implémentation vanilla : elle ajoute un but de MÊLÉE dès
     * que le mob n'a pas d'arc en main, ce qui ferait charger l'artilleur.
     * (Appelée depuis le constructeur d'AbstractSkeletonEntity → doit rester
     * sans effet de bord sur des champs non encore initialisés.)
     */
    @Override public void updateAttackType() {}

    @Override
    protected void initGoals() {
        this.goalSelector.add(0, new SwimGoal(this));
        this.goalSelector.add(2, new EscapeSunlightGoal(this, 1.0));
        this.goalSelector.add(3, new FleeEntityGoal<>(this, PlayerEntity.class, (float) MIN_RANGE, 1.0, 1.25));
        this.goalSelector.add(5, new WanderAroundFarGoal(this, 0.8));
        this.goalSelector.add(6, new LookAtEntityGoal(this, PlayerEntity.class, (float) RANGE));
        this.goalSelector.add(6, new LookAroundGoal(this));
        this.targetSelector.add(1, new RevengeGoal(this));
        this.targetSelector.add(2, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();

        if (cooldown > 0) cooldown--;

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) { fuse = 0; return; }

        double d2 = squaredDistanceTo(target);
        if (d2 > RANGE * RANGE) { fuse = 0; return; }

        // ── mèche allumée : il se fige, on VOIT le coup arriver ──────────
        if (fuse > 0) {
            getLookControl().lookAt(target, 30f, 30f);
            setVelocity(getVelocity().multiply(0.4, 1, 0.4));
            world.spawnParticles(ParticleTypes.SMOKE, getX(), getY() + 1.4, getZ(), 2, 0.15, 0.1, 0.15, 0.01);
            if (fuse % 7 == 0) {
                world.spawnParticles(ParticleTypes.CRIT, getX(), getY() + 1.5, getZ(), 4, 0.2, 0.1, 0.2, 0.05);
            }
            if (--fuse == 0) fireAt(target);
            return;
        }

        if (cooldown == 0 && d2 > MIN_RANGE * MIN_RANGE && getVisibilityCache().canSee(target)) {
            fuse = TELEGRAPH;
            cooldown = COOLDOWN;
            world.playSound(null, getBlockPos(), SoundEvents.ITEM_FLINTANDSTEEL_USE,
                    SoundCategory.HOSTILE, 1.4f, 0.7f);
        }
    }

    /** tire un boulet en cloche vers la cible (public : réutilisable par le raid). */
    public void fireAt(LivingEntity target) {
        if (getWorld().isClient) return;
        UndeadCannonballEntity ball = new UndeadCannonballEntity(getWorld(), this);
        ball.setPosition(getX(), getEyeY() - 0.15, getZ());
        double dx = target.getX() - getX();
        double dz = target.getZ() - getZ();
        double dy = target.getBodyY(0.4) - ball.getY();
        double flat = Math.sqrt(dx * dx + dz * dz);
        // compensation d'arc proportionnelle à la portée : le boulet retombe sur la cible
        ball.setVelocity(dx, dy + flat * 0.18, dz, 1.05f, 5.0f);
        getWorld().spawnEntity(ball);
        getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.HOSTILE, 0.8f, 1.9f);
        ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.LARGE_SMOKE,
                getX(), getEyeY(), getZ(), 12, 0.3, 0.2, 0.3, 0.06);
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (getWorld().isClient) return;
        dropStack(new ItemStack(Items.BONE, 1 + random.nextInt(3)));
        dropStack(new ItemStack(Items.GUNPOWDER, 1 + random.nextInt(3)));
        if (random.nextFloat() < 0.12f) dropStack(new ItemStack(Items.FIRE_CHARGE, 1 + random.nextInt(2)));
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 18);
        }
    }
}
