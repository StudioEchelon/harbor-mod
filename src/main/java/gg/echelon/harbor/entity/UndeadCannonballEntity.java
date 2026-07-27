package gg.echelon.harbor.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * BOULET DU CANONNIER — projectile en cloche du {@link CannoneerSkeletonEntity}
 * (et, plus tard, du raid pirate). À l'impact : petite déflagration de zone,
 * dégâts modérés dégressifs + recul.
 *
 * <p>DIFFÉRENCE VOLONTAIRE avec {@link CannonballEntity} (le boulet du canon
 * joueur) : celui-ci ne casse AUCUN bloc. Un mob qui pilonne un raft à
 * {@code createExplosion(…, TNT)} finirait par le couler tout seul, sans
 * qu'aucun joueur n'ait le moindre recours. Les dégâts sont appliqués à la
 * main, rien ne touche au terrain.</p>
 */
public class UndeadCannonballEntity extends ThrownItemEntity implements FlyingItemEntity {

    /** rayon de la déflagration. */
    private static final double BLAST_RADIUS = 3.0;
    /** dégâts au point d'impact (dégressifs jusqu'à 0 au bord). */
    private static final float BLAST_DAMAGE = 7.0f;

    public UndeadCannonballEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public UndeadCannonballEntity(World world, LivingEntity owner) {
        super(gg.echelon.harbor.HarborUndead.UNDEAD_CANNONBALL, owner, world);
    }

    @Override protected Item getDefaultItem() { return Items.FIRE_CHARGE; }

    /** plus lourd qu'un projectile jeté : vraie trajectoire en cloche. */
    @Override protected double getGravity() { return 0.055; }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) {
            getWorld().addParticle(ParticleTypes.SMOKE, getX(), getY(), getZ(), 0, 0.01, 0);
            return;
        }
        // il coule : mèche noyée, il éclate au fond plutôt que de dériver
        if (isTouchingWater() && this.age > 6) burst();
        if (this.age > 200) discard();
    }

    @Override
    protected void onCollision(HitResult hitResult) {
        super.onCollision(hitResult);
        if (!getWorld().isClient) burst();
    }

    private void burst() {
        if (isRemoved()) return;
        ServerWorld world = (ServerWorld) getWorld();
        Vec3d c = getPos();
        Entity shooter = getOwner();
        discard();

        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.HOSTILE, 0.9f, 1.5f);
        world.spawnParticles(ParticleTypes.EXPLOSION, c.x, c.y, c.z, 1, 0, 0, 0, 0);
        world.spawnParticles(ParticleTypes.LARGE_SMOKE, c.x, c.y, c.z, 14, 0.8, 0.5, 0.8, 0.05);
        if (isTouchingWater()) {
            world.spawnParticles(ParticleTypes.SPLASH, c.x, c.y, c.z, 30, 1.0, 0.4, 1.0, 0.2);
        }

        // ZONE : dégâts dégressifs, jamais sur le tireur ni sur ses congénères
        for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class,
                getBoundingBox().expand(BLAST_RADIUS), le -> le.isAlive())) {
            if (e == shooter || e instanceof CannoneerSkeletonEntity
                    || e instanceof CrewSkeletonEntity || e instanceof CorsairDrownedEntity) continue;
            double d = e.getPos().add(0, e.getHeight() * 0.5, 0).distanceTo(c);
            if (d > BLAST_RADIUS) continue;
            float f = (float) (1.0 - d / BLAST_RADIUS);
            e.damage(world.getDamageSources().explosion(this, shooter), BLAST_DAMAGE * f);
            Vec3d push = e.getPos().subtract(c).normalize().multiply(0.45 * f);
            e.addVelocity(push.x, 0.28 * f, push.z);
            e.velocityModified = true;
        }
    }
}
