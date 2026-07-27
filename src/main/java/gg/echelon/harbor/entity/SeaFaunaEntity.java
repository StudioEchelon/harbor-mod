package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.WaterCreatureEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * BASE de la faune marine Harbor (12 mobs de {@code HarborFauna}).
 * Même philosophie que {@link SharkEntity} : IA 100 % manuelle (pas de goals
 * vanilla), nage par {@link #steer} + {@link #faceVelocity}, despawn quand
 * plus personne à moins de {@link #DESPAWN_RADIUS} blocs (cohérent avec le
 * cap local de spawn à 48 : rayon de despawn > rayon de cap, la population
 * ne « fuit » pas).
 */
public abstract class SeaFaunaEntity extends WaterCreatureEntity {

    /** rayon de despawn — TOUJOURS > au rayon de cap (48) de HarborFauna. */
    public static final int DESPAWN_RADIUS = 64;

    protected SeaFaunaEntity(EntityType<? extends WaterCreatureEntity> type, World world) {
        super(type, world);
    }

    @Override protected void initGoals() {}   // IA manuelle

    @Override
    public void travel(Vec3d input) {
        if (isTouchingWater()) {
            move(MovementType.SELF, getVelocity());
        } else {
            super.travel(input);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (!isTouchingWater()) {
            setVelocity(getVelocity().multiply(0.96));
            return;
        }
        // despawn : plus personne dans le coin (id-stagger pour lisser le scan)
        if ((this.age + getId()) % 100 == 0
                && getWorld().getClosestPlayer(this, DESPAWN_RADIUS) == null) {
            discard();
            return;
        }
        tickSea();
    }

    /** un tick de comportement, garanti côté serveur et dans l'eau. */
    protected abstract void tickSea();

    /** lissage de trajectoire (même helper que SharkEntity). */
    protected void steer(Vec3d desired, double speed) {
        if (desired.lengthSquared() < 0.01) return;
        Vec3d v = desired.normalize().multiply(speed);
        setVelocity(getVelocity().multiply(0.72).add(v.multiply(0.28)));
    }

    /** orientation dans le sens de la nage. */
    protected void faceVelocity() {
        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.03) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw); this.bodyYaw = yaw; this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }
    }

    /** XP métier au tueur (hooks PUBLICS de Jobs, jamais modifiés ici). */
    protected void grantJobXp(DamageSource source,
                              gg.echelon.harbor.game.Jobs.Job job, int xp) {
        if (source.getAttacker() instanceof ServerPlayerEntity spl) {
            gg.echelon.harbor.game.Jobs.addXp(spl, job, xp);
        }
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
