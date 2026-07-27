package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.goal.WanderAroundFarGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

/** Le Capitaine Maudit — boss de donjon, rendu avec le mesh fantôme animé. */
public class CaptainEntity extends HostileEntity {

    /**
     * PLAFOND DUR de population par monde. Le Capitaine est
     * {@code setPersistent()} : le despawn vanilla ne s'applique pas. Un donjon
     * abandonné ou un événement de monde expiré laissait donc un boss complet
     * (goals de pathfinding + ciblage) tické à vie.
     */
    private static final int MAX_PER_WORLD = 4;

    private static final double ABANDON_RADIUS = 160.0;
    private static final int ABANDON_CHECKS = 6;    // 6 × 100 ticks = 30 s

    private int lonely = 0;

    public CaptainEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        setPersistent();
        this.experiencePoints = 40;
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (this.age == 1) {
            int others = getWorld().getEntitiesByClass(CaptainEntity.class,
                    getBoundingBox().expand(512), e -> e != this && e.isAlive()).size();
            if (others >= MAX_PER_WORLD) { discard(); return; }
        }

        // DESPAWN D'ABANDON : personne à 160 blocs pendant 30 s → il s'efface.
        if (this.age > 600 && this.age % 100 == 0) {
            if (getWorld().getClosestPlayer(this, ABANDON_RADIUS) == null) {
                if (++lonely >= ABANDON_CHECKS) discard();
            } else {
                lonely = 0;
            }
        }
    }

    @Override
    protected void initGoals() {
        goalSelector.add(1, new SwimGoal(this));
        goalSelector.add(2, new MeleeAttackGoal(this, 1.0, false));
        goalSelector.add(7, new WanderAroundFarGoal(this, 0.8));
        goalSelector.add(8, new LookAtEntityGoal(this, PlayerEntity.class, 14f));
        targetSelector.add(1, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
    }

    public static DefaultAttributeContainer.Builder createCaptainAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 100)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.22)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 6)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.7);
    }

    @Override protected SoundEvent getAmbientSound() { return SoundEvents.ENTITY_DROWNED_AMBIENT; }
    @Override protected SoundEvent getHurtSound(net.minecraft.entity.damage.DamageSource s) { return SoundEvents.ENTITY_DROWNED_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_DROWNED_DEATH; }
    @Override public float getSoundPitch() { return 0.7f; }   // voix caverneuse
}
