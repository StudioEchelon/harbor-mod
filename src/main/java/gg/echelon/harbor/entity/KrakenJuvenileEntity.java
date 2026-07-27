package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * KRAKEN JUVÉNILE — hostile RARE, petit cousin du {@link KrakenEntity} (boss).
 * Il rôde en drift lent ; quand un joueur s'approche, ses tentacules
 * l'AGRIPPENT ({@link #GRAB_TICKS} ticks) et le TIRENT vers le fond avant de
 * le relâcher. Pas de boss bar, pas d'aspiration de zone — un mob de rencontre,
 * pas un événement.
 */
public class KrakenJuvenileEntity extends SeaFaunaEntity {

    private static final double GRAB_RANGE = 5.0;
    private static final int GRAB_TICKS = 60;   // 3 s tiré vers le fond
    private static final int GRAB_CD = 200;

    private double driftAngle = Math.random() * Math.PI * 2;
    private int grabCd = 0;
    private int grabTimer = 0;
    private PlayerEntity grabbed;

    public KrakenJuvenileEntity(EntityType<? extends KrakenJuvenileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 10;
    }

    public static DefaultAttributeContainer.Builder createKrakenJuvenileAttributes() {
        return net.minecraft.entity.mob.MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 22)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.25);
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.INK_SAC, 2 + random.nextInt(3)));
            if (random.nextFloat() < 0.2f) dropStack(new ItemStack(Items.PRISMARINE_SHARD, 1 + random.nextInt(2)));
        }
    }

    @Override
    protected void tickSea() {
        if (grabCd > 0) grabCd--;

        if (grabTimer > 0) {
            grabTimer--;
            if (grabbed != null && grabbed.isAlive() && !grabbed.isCreative() && !grabbed.isSpectator()) {
                Vec3d down = getPos().add(0, -1.2, 0).subtract(grabbed.getPos());
                grabbed.addVelocity(down.x * 0.05, -0.10, down.z * 0.05);
                grabbed.velocityModified = true;
                if (grabTimer % 20 == 0) {
                    grabbed.damage(getWorld().getDamageSources().mobAttack(this), 2f);
                }
            } else {
                grabTimer = 0;
            }
            if (grabTimer == 0) { grabbed = null; grabCd = GRAB_CD; }
            faceVelocity();
            return;
        }

        PlayerEntity near = getWorld().getClosestPlayer(this, GRAB_RANGE);
        if (grabCd == 0 && near != null && near.isTouchingWater()) {
            grabbed = near;
            grabTimer = GRAB_TICKS;
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_SQUID_HURT,
                    SoundCategory.HOSTILE, 1.2f, 0.5f);
            faceVelocity();
            return;
        }

        driftAngle += 0.01;
        steer(new Vec3d(Math.cos(driftAngle) * 0.6, Math.sin(driftAngle * 0.5) * 0.2, Math.sin(driftAngle) * 0.6), 0.05);
        faceVelocity();
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
