package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * ROI SQUELETTE — mini-boss « invocateur ». Couronne d'or terni, lame massive.
 *
 * <p>Phase 1 : mêlée lourde + une vague de 3 squelettes d'équipage toutes les
 * 25 s.<br>
 * Phase 2 (≤ 50 % PV) : vague immédiate, cadence d'invocation doublée, et une
 * BALAYAGE circulaire de la grande lame toutes les 6 s (6 dégâts + recul dans
 * 4 blocs) — sinon le combat au contact devient trivial une fois la meute
 * nettoyée.</p>
 *
 * <p>Le cap de meute ({@link #MINION_CAP}) compte SES sbires (id d'invocateur),
 * pas les squelettes du décor.</p>
 */
public class SkeletonKingEntity extends UndeadBossEntity {

    private static final int MINION_CAP = 6;
    private static final int MINION_LIFE = 2400;
    private static final int SUMMON_CD_P1 = 500;
    private static final int SUMMON_CD_P2 = 250;
    private static final int SWEEP_CD = 120;
    private static final double SWEEP_RADIUS = 4.0;

    private int summonCd = 200;
    private int sweepCd = SWEEP_CD;

    public SkeletonKingEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 150;
        if (!world.isClient) {
            ItemStack blade = new ItemStack(Items.IRON_SWORD);
            blade.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME,
                    Text.literal("§eLame du Roi"));
            equipStack(EquipmentSlot.MAINHAND, blade);
            setEquipmentDropChance(EquipmentSlot.MAINHAND, 0f);
        }
    }

    public static DefaultAttributeContainer.Builder createSkeletonKingAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 200)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 9)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.30)
                .add(EntityAttributes.GENERIC_ARMOR, 8)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 40)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.7);
    }

    @Override protected Text bossName() { return Text.literal("☠ LE ROI SQUELETTE"); }
    @Override protected BossBar.Color barColor() { return BossBar.Color.WHITE; }
    @Override protected int goldReward() { return 400; }

    @Override
    protected ItemStack trophy() {
        return new ItemStack(gg.echelon.harbor.HarborUndead.SKELETON_KING_CROWN);
    }

    @Override
    protected void onPhase2(ServerWorld world) {
        summonWave(world, 3);
        summonCd = SUMMON_CD_P2;
    }

    @Override
    protected void tickBoss(ServerWorld world) {
        if (this.age % 6 == 0) {
            world.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME,
                    getX(), getY() + 2.2, getZ(), 1, 0.4, 0.2, 0.4, 0.0);
        }

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) return;

        if (--summonCd <= 0) {
            summonCd = phase2 ? SUMMON_CD_P2 : SUMMON_CD_P1;
            summonWave(world, phase2 ? 3 : 2);
        }

        // BALAYAGE — seulement en phase 2, et seulement si quelqu'un est au contact
        if (phase2 && --sweepCd <= 0 && squaredDistanceTo(target) < 36) {
            sweepCd = SWEEP_CD;
            sweep(world);
        }
    }

    private void sweep(ServerWorld world) {
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP,
                SoundCategory.HOSTILE, 1.6f, 0.55f);
        world.spawnParticles(ParticleTypes.SWEEP_ATTACK, getX(), getY() + 1.2, getZ(),
                12, SWEEP_RADIUS * 0.5, 0.3, SWEEP_RADIUS * 0.5, 0.0);
        for (PlayerEntity pl : world.getPlayers()) {
            if (pl.isCreative() || pl.isSpectator()) continue;
            if (pl.squaredDistanceTo(this) > SWEEP_RADIUS * SWEEP_RADIUS) continue;
            pl.damage(world.getDamageSources().mobAttack(this), 6f);
            Vec3d away = pl.getPos().subtract(getPos()).normalize();
            pl.addVelocity(away.x * 0.9, 0.45, away.z * 0.9);
            pl.velocityModified = true;
        }
    }

    /** vague de squelettes d'équipage — PUBLIC, réutilisable par la lune de sang. */
    public void summonWave(ServerWorld world, int count) {
        int alive = world.getEntitiesByClass(CrewSkeletonEntity.class,
                getBoundingBox().expand(48), s -> s.isAlive() && s.summonedBy() == getId()).size();
        int room = MINION_CAP - alive;
        if (room <= 0) return;
        count = Math.min(count, room);

        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_EVOKER_PREPARE_SUMMON,
                SoundCategory.HOSTILE, 1.4f, 0.8f);
        for (int i = 0; i < count; i++) {
            double a = random.nextDouble() * Math.PI * 2;
            double r = 2.0 + random.nextDouble() * 3.0;
            double x = getX() + Math.cos(a) * r, z = getZ() + Math.sin(a) * r;
            CrewSkeletonEntity minion = gg.echelon.harbor.HarborUndead.CREW_SKELETON.create(world);
            if (minion == null) continue;
            minion.refreshPositionAndAngles(x, getY(), z, random.nextFloat() * 360f, 0);
            minion.markSummoned(getId(), MINION_LIFE);
            minion.setTarget(getTarget());
            world.spawnEntity(minion);
            world.spawnParticles(ParticleTypes.SOUL, x, getY() + 0.5, z, 18, 0.3, 0.6, 0.3, 0.04);
        }
    }

    @Override protected net.minecraft.sound.SoundEvent getAmbientSound() { return SoundEvents.ENTITY_SKELETON_AMBIENT; }
    @Override protected net.minecraft.sound.SoundEvent getHurtSound(net.minecraft.entity.damage.DamageSource s) { return SoundEvents.ENTITY_SKELETON_HURT; }
    @Override protected net.minecraft.sound.SoundEvent getDeathSound() { return SoundEvents.ENTITY_SKELETON_DEATH; }
    @Override public float getSoundPitch() { return 0.55f; }
}
