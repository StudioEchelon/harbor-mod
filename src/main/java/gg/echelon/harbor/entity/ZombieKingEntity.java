package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * ROI ZOMBIE — mini-boss « masse ». Énorme, lent, quasi inexpulsable, il n'a
 * qu'une idée : arriver au contact et FRAPPER LE SOL.
 *
 * <p>La frappe au sol est le cœur du pattern : {@link #SLAM_TELEGRAPH} ticks
 * les bras levés (il s'immobilise, particules + grondement), puis onde de choc
 * qui projette tout ce qui est dans {@link #slamRadius()}. Comme il ne peut
 * pas courir après une cible qui esquive, tout le combat consiste à lire le
 * télégraphe et à sortir du cercle.</p>
 *
 * <p>Phase 2 (≤ 50 % PV) : cadence de frappe presque doublée, rayon élargi et
 * il gagne un pas de charge — la fenêtre d'esquive se referme.</p>
 */
public class ZombieKingEntity extends UndeadBossEntity {

    private static final int SLAM_CD_P1 = 160;
    private static final int SLAM_CD_P2 = 90;
    private static final int SLAM_TELEGRAPH = 30;

    private int slamCd = 100;
    /** > 0 = bras levés, décompte avant l'onde. */
    private int slamWindup = 0;

    public ZombieKingEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 170;
    }

    public static DefaultAttributeContainer.Builder createZombieKingAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 280)
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 12)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.19)   // LENT : c'est sa faiblesse
                .add(EntityAttributes.GENERIC_ARMOR, 10)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 40)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 1.0)
                .add(EntityAttributes.GENERIC_ATTACK_KNOCKBACK, 1.5);
    }

    @Override protected Text bossName() { return Text.literal("☠ LE ROI ZOMBIE"); }
    @Override protected BossBar.Color barColor() { return BossBar.Color.GREEN; }
    @Override protected int goldReward() { return 450; }

    @Override
    protected ItemStack trophy() {
        return new ItemStack(gg.echelon.harbor.HarborUndead.ZOMBIE_KING_CROWN);
    }

    /** rayon de l'onde de choc — élargi en phase 2. */
    public double slamRadius() { return phase2 ? 8.0 : 5.5; }

    /** état du télégraphe, lu par le rendu (bras levés). */
    public boolean isWindingUp() { return slamWindup > 0; }

    @Override
    protected void onPhase2(ServerWorld world) {
        slamCd = 20;                      // enchaîne presque tout de suite
        world.spawnParticles(ParticleTypes.EXPLOSION, getX(), getY() + 1.5, getZ(), 3, 1, 1, 1, 0);
    }

    @Override
    protected void tickBoss(ServerWorld world) {
        if (this.age % 8 == 0) {
            world.spawnParticles(ParticleTypes.ITEM_SLIME, getX(), getY() + 1.8, getZ(),
                    2, 0.6, 0.5, 0.6, 0.0);
        }

        // ── télégraphe : il se fige, bras levés ────────────────────────
        if (slamWindup > 0) {
            setVelocity(getVelocity().multiply(0.2, 1, 0.2));
            getNavigation().stop();
            double r = slamRadius();
            if (slamWindup % 5 == 0) {
                // cercle d'alerte au sol : on VOIT la zone à quitter
                for (int i = 0; i < 20; i++) {
                    double a = i / 20.0 * Math.PI * 2;
                    world.spawnParticles(ParticleTypes.CRIT,
                            getX() + Math.cos(a) * r, getY() + 0.15, getZ() + Math.sin(a) * r,
                            1, 0, 0, 0, 0);
                }
            }
            if (--slamWindup == 0) slam(world);
            return;
        }

        LivingEntity target = getTarget();
        if (target == null || !target.isAlive()) return;

        if (--slamCd <= 0 && squaredDistanceTo(target) < 12 * 12) {
            slamCd = phase2 ? SLAM_CD_P2 : SLAM_CD_P1;
            slamWindup = SLAM_TELEGRAPH;
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_RAVAGER_ROAR,
                    SoundCategory.HOSTILE, 1.4f, 0.5f);
        }
    }

    /** onde de choc : dégâts dégressifs + projection verticale. */
    private void slam(ServerWorld world) {
        double r = slamRadius();
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.HOSTILE, 1.5f, 0.5f);
        world.spawnParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.2, getZ(), 4, r * 0.4, 0.1, r * 0.4, 0);
        world.spawnParticles(ParticleTypes.CLOUD, getX(), getY() + 0.2, getZ(), 60, r * 0.5, 0.2, r * 0.5, 0.12);
        world.spawnParticles(ParticleTypes.SPLASH, getX(), getY() + 0.4, getZ(), 40, r * 0.5, 0.3, r * 0.5, 0.2);

        for (PlayerEntity pl : world.getPlayers()) {
            if (pl.isCreative() || pl.isSpectator()) continue;
            double d2 = pl.squaredDistanceTo(this);
            if (d2 > r * r) continue;
            float f = (float) (1.0 - Math.sqrt(d2) / r);
            pl.damage(world.getDamageSources().mobAttack(this), 5f + 6f * f);
            Vec3d away = pl.getPos().subtract(getPos());
            if (away.lengthSquared() < 0.01) away = new Vec3d(0.1, 0, 0.1);
            away = away.normalize();
            // le raft aussi encaisse : on projette le véhicule si le joueur est dessus
            var ride = pl.hasVehicle() ? pl.getVehicle() : pl;
            ride.addVelocity(away.x * 1.5 * f, 0.75 * f + 0.25, away.z * 1.5 * f);
            ride.velocityModified = true;
        }
    }

    @Override protected net.minecraft.sound.SoundEvent getAmbientSound() { return SoundEvents.ENTITY_ZOMBIE_AMBIENT; }
    @Override protected net.minecraft.sound.SoundEvent getHurtSound(net.minecraft.entity.damage.DamageSource s) { return SoundEvents.ENTITY_ZOMBIE_HURT; }
    @Override protected net.minecraft.sound.SoundEvent getDeathSound() { return SoundEvents.ENTITY_ZOMBIE_DEATH; }
    @Override public float getSoundPitch() { return 0.5f; }
}
