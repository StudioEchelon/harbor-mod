package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.FireZones;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.projectile.thrown.ThrownEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.World;

/** Bouteille de rhum enflammée : vrille en l'air, explose en ZONE DE FLAMMES à l'impact. */
public class RumBottleEntity extends ThrownEntity {

    public RumBottleEntity(EntityType<? extends ThrownEntity> type, World world) {
        super(type, world);
    }

    public RumBottleEntity(EntityType<? extends ThrownEntity> type, LivingEntity owner, World world) {
        super(type, owner, world);
    }

    @Override protected void initDataTracker(net.minecraft.entity.data.DataTracker.Builder builder) {}

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        // mèche qui brûle en vol
        if (this.age % 2 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.FLAME,
                    getX(), getY() + 0.15, getZ(), 1, 0.03, 0.03, 0.03, 0.01);
        }
    }

    @Override
    protected void onCollision(HitResult hit) {
        super.onCollision(hit);
        if (getWorld().isClient) return;
        ServerWorld world = (ServerWorld) getWorld();
        world.playSound(null, getBlockPos(), SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1f, 0.9f);
        world.playSound(null, getBlockPos(), SoundEvents.ITEM_FIRECHARGE_USE, SoundCategory.PLAYERS, 1f, 0.8f);
        world.spawnParticles(ParticleTypes.LAVA, getX(), getY() + 0.2, getZ(), 20, 1.2, 0.3, 1.2, 0.1);
        FireZones.ignite(world, getPos(), getOwner());
        discard();
    }
}
