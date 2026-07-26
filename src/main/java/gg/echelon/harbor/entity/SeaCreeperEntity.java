package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;

/** CREEPER DES ABYSSES : rôde sur le fond marin, ne se noie jamais, traîne un
 *  rideau de bulles. Son explosion sous l'eau reste dévastatrice. */
public class SeaCreeperEntity extends CreeperEntity {

    public SeaCreeperEntity(EntityType<? extends CreeperEntity> type, World world) {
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
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }

    @Override
    public void tick() {
        super.tick();
        if (!getWorld().isClient && isTouchingWater() && this.age % 8 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE,
                    getX(), getY() + 0.8, getZ(), 3, 0.25, 0.4, 0.25, 0.02);
        }
    }
}
