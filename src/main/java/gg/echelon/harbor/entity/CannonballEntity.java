package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.World;

/** BOULET DE CANON : arc balistique, explose à l'impact (blocs compris — le
 *  PvP naval, c'est du bois qui vole). S'il coule trop longtemps, il saute. */
public class CannonballEntity extends ThrownItemEntity implements FlyingItemEntity {

    private int wetTicks = 0;

    public CannonballEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    @Override protected Item getDefaultItem() { return Items.FIRE_CHARGE; }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) {
            getWorld().addParticle(ParticleTypes.SMOKE, getX(), getY(), getZ(), 0, 0.01, 0);
            return;
        }
        if (isTouchingWater() && ++wetTicks > 14) explode();
        if (this.age > 200) discard();
    }

    @Override
    protected void onCollision(HitResult hitResult) {
        super.onCollision(hitResult);
        if (!getWorld().isClient) explode();
    }

    private void explode() {
        if (isRemoved()) return;
        ServerWorld world = (ServerWorld) getWorld();
        discard();
        // Tir LOURD : explosion qui casse les blocs (rayon borné à ~2.6 pour
        // éviter le lag d'une TNT géante) + dégâts/recul aux entités touchés,
        // gérés nativement par createExplosion. DESTROY_WITH_DECAY = les blocs
        // droppent une partie de leur loot (PvP naval, pas rasage total).
        // ⚠️ NON protégé : aucune vérif de claim/clan ici — le rayon borné est
        //     le seul garde-fou. À câbler sur un système de protection si besoin.
        world.createExplosion(this, getX(), getY(), getZ(), 2.6f, World.ExplosionSourceType.TNT);
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY(), getZ(), 1, 0, 0, 0, 0);
        world.spawnParticles(ParticleTypes.LARGE_SMOKE, getX(), getY(), getZ(), 25, 1.2, 0.8, 1.2, 0.1);
        if (isTouchingWater()) {
            world.spawnParticles(ParticleTypes.SPLASH, getX(), getY(), getZ(), 40, 1.4, 0.6, 1.4, 0.25);
        }
    }
}
