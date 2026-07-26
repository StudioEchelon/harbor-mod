package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.SkeletonEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;

/** ARCHER DU RÉCIF : squelette couvert de corail qui tire depuis le fond —
 *  ses flèches fusent même sous l'eau (pas de traînée qui les freine trop). */
public class SeaArcherEntity extends SkeletonEntity {

    public SeaArcherEntity(EntityType<? extends SkeletonEntity> type, World world) {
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
    public boolean isAffectedByDaylight() { return false; }   // l'eau le protège du soleil

    @Override
    public void tick() {
        super.tick();
        if (!getWorld().isClient && isTouchingWater() && this.age % 12 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.BUBBLE_POP,
                    getX(), getY() + 1.2, getZ(), 2, 0.2, 0.3, 0.2, 0.01);
        }
    }
}
