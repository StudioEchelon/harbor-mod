package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityDimensions;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * RAIE MANTA — passive, majestueuse : glisse en grandes ellipses à mi-eau,
 * battements d'ailes lents (client). CLIC DROIT à main vide : on SURFE sur
 * son dos quelques secondes ({@link #RIDE_TICKS}), puis elle plonge d'un coup
 * de rein et éjecte poliment son passager. Frappée, elle sonde (pique vers le
 * fond) sans jamais riposter.
 */
public class MantaRayEntity extends SeaFaunaEntity {

    private static final int RIDE_TICKS = 140;   // ~7 s de surf
    private double glideAngle = Math.random() * Math.PI * 2;
    private int rideTimer = 0;
    private int diveTicks = 0;

    public MantaRayEntity(EntityType<? extends MantaRayEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createMantaAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 30)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.5)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.7);
    }

    @Override
    protected void tickSea() {
        if (diveTicks > 0) {
            diveTicks--;
            steer(new Vec3d(Math.cos(glideAngle), -0.8, Math.sin(glideAngle)), 0.28);
            faceVelocity();
            return;
        }

        // glisse : grande ellipse, houle verticale douce
        glideAngle += hasPassengers() ? 0.012 : 0.007;
        double bob = Math.sin(this.age * 0.025) * 0.3;
        double surfY = getWorld() instanceof ServerWorld sw
                && gg.echelon.harbor.game.Rafts.isSeaWorld(sw)
                ? gg.echelon.harbor.game.Rafts.seaSurfaceY(sw) : getY() + 6;
        double targetY = hasPassengers() ? surfY - 1.2 : surfY - 7 + bob;
        Vec3d aim = new Vec3d(Math.cos(glideAngle) * 1.4, (targetY - getY()) * 0.1,
                Math.sin(glideAngle) * 1.4);
        steer(aim, hasPassengers() ? 0.20 : 0.10);
        faceVelocity();

        // fin du surf : elle sonde et éjecte
        if (hasPassengers() && ++rideTimer > RIDE_TICKS) {
            removeAllPassengers();
            rideTimer = 0;
            diveTicks = 40;
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_SPLASH,
                    SoundCategory.NEUTRAL, 1f, 0.8f);
        }
    }

    @Override
    protected ActionResult interactMob(PlayerEntity player, Hand hand) {
        if (!player.getStackInHand(hand).isEmpty() || hasPassengers() || diveTicks > 0) {
            return super.interactMob(player, hand);
        }
        if (!getWorld().isClient) {
            rideTimer = 0;
            player.startRiding(this, true);
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_AMBIENT_WATER,
                    SoundCategory.NEUTRAL, 1f, 1.1f);
        }
        return ActionResult.SUCCESS;
    }

    /** frappée : elle sonde immédiatement (fuite verticale), jamais de riposte. */
    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient) {
            removeAllPassengers();
            diveTicks = 60;
        }
        return hit;
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.COD, 1 + random.nextInt(2)));
            if (random.nextFloat() < 0.25f) dropStack(new ItemStack(Items.PRISMARINE_SHARD));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.PECHEUR, 8);
        }
    }
}
