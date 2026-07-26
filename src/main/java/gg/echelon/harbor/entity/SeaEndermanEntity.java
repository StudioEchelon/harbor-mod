package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

/** ENDERMAN DES PROFONDEURS : l'eau ne le blesse plus — il en vient. Se
 *  téléporte dans des gerbes de bulles, regard cyan dans le noir des fonds. */
public class SeaEndermanEntity extends EndermanEntity {

    public SeaEndermanEntity(EntityType<? extends EndermanEntity> type, World world) {
        super(type, world);
        this.moveControl = new net.minecraft.entity.ai.control.AquaticMoveControl(this, 85, 10, 0.12f, 0.6f, true);
        this.setPathfindingPenalty(net.minecraft.entity.ai.pathing.PathNodeType.WATER, 0.0f);
    }
    @Override
    protected net.minecraft.entity.ai.pathing.EntityNavigation createNavigation(World world) {
        return new net.minecraft.entity.ai.pathing.AmphibiousSwimNavigation(this, world);
    }

    @Override
    public boolean isPushedByFluids() { return false; }


    @Override
    public boolean hurtByWater() { return false; }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (isTouchingWater() && this.age % 6 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE,
                    getX(), getY() + 1.6, getZ(), 4, 0.3, 0.8, 0.3, 0.02);
        }
        // téléportations erratiques dans l'eau : gerbe de bulles + son grave
        if (isTouchingWater() && this.age % 100 == 0 && random.nextFloat() < 0.35f) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE_COLUMN_UP,
                    getX(), getY(), getZ(), 30, 0.5, 1.2, 0.5, 0.08);
            teleportRandomly();
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                    SoundCategory.HOSTILE, 1f, 0.6f);
        }
    }
}
