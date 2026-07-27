package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * REQUIN TAUREAU — hostile massif, museau court. UNE SEULE charge par cycle :
 * télégraphiée ~1 s (immobile, tremble, grogne) puis fonce en ligne droite
 * très vite (gros dégâts + knockback). Ensuite gros cooldown 10-15 s pendant
 * lequel il tourne autour de sa cible, VULNÉRABLE, sans attaquer.
 */
public class BullSharkEntity extends HostileEntity {

    private static final double DETECT_RANGE = 22.0;
    private static final int TELEGRAPH_TICKS = 20;   // ~1 s
    private static final int CHARGE_TICKS = 16;
    private static final double CHARGE_SPEED = 0.95;

    private double orbit = Math.random() * Math.PI * 2;
    private int telegraphTimer = 0;
    private int chargeTimer = 0;
    private int cooldown = 0;
    private Vec3d chargeDir = Vec3d.ZERO;
    private PlayerEntity cachedTarget;

    public BullSharkEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 14;
    }

    @Override protected void initGoals() {}

    public static DefaultAttributeContainer.Builder createBullSharkAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 40)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.55)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.5);
    }

    @Override
    public void travel(Vec3d input) {
        if (isTouchingWater()) move(MovementType.SELF, getVelocity());
        else super.travel(input);
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(gg.echelon.harbor.HarborFoods.RAW_SHARK_MEAT, 2 + random.nextInt(2)));
            dropStack(new ItemStack(gg.echelon.harbor.HarborArmor.SHARK_LEATHER, 1 + random.nextInt(2)));
            // dent de requin taureau : à ajouter côté HarborArmor/Shop plus tard —
            // pour l'instant on drop un peu plus de cuir en compensation.
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (!isTouchingWater()) { setVelocity(getVelocity().multiply(0.96)); return; }

        if (cooldown > 0) cooldown--;

        if (this.age % 5 == 0 || cachedTarget == null) {
            cachedTarget = getWorld().getClosestPlayer(this, DETECT_RANGE);
        }
        PlayerEntity target = cachedTarget;
        if (target != null && (!target.isAlive() || target.isRemoved()
                || target.isCreative() || target.isSpectator())) target = null;

        if (target == null) {
            if (this.age % 100 == 0 && getWorld().getClosestPlayer(this, 64) == null) { discard(); return; }
            orbit += 0.01;
            steer(new Vec3d(Math.cos(orbit), 0, Math.sin(orbit)), 0.08);
            faceVelocity();
            return;
        }

        // CHARGE en cours : ligne droite, rapide, dégâts au contact
        if (chargeTimer > 0) {
            chargeTimer--;
            setVelocity(chargeDir.multiply(CHARGE_SPEED));
            if (squaredDistanceTo(target) < 4.0) {
                target.damage(getWorld().getDamageSources().mobAttack(this), 9f);
                Vec3d kb = target.getPos().subtract(getPos()).normalize();
                target.addVelocity(kb.x * 1.1, 0.45, kb.z * 1.1);
                target.velocityModified = true;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 1.2f, 0.4f);
                chargeTimer = 0;
                cooldown = 200 + random.nextInt(100);   // 10-15 s vulnérable
            }
            if (chargeTimer == 0 && cooldown == 0) cooldown = 200 + random.nextInt(100);
            faceVelocity();
            return;
        }

        // TÉLÉGRAPHIE : immobile, tremble, prépare la charge
        if (telegraphTimer > 0) {
            telegraphTimer--;
            setVelocity(getVelocity().multiply(0.5));
            if (telegraphTimer == 0) {
                chargeDir = target.getPos().subtract(getPos()).normalize();
                chargeTimer = CHARGE_TICKS;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_HURT,
                        SoundCategory.HOSTILE, 1.4f, 0.3f);
            }
            faceVelocity();
            return;
        }

        // COOLDOWN : tourne autour de la cible, vulnérable, n'attaque pas
        if (cooldown > 0) {
            orbit += 0.02;
            double ringR = 9.0;
            Vec3d ring = target.getPos().add(Math.cos(orbit) * ringR, -0.5, Math.sin(orbit) * ringR);
            steer(ring.subtract(getPos()), 0.20);
            faceVelocity();
            return;
        }

        // prêt : si la cible est assez proche, démarre la télégraphie
        if (squaredDistanceTo(target) < DETECT_RANGE * DETECT_RANGE) {
            telegraphTimer = TELEGRAPH_TICKS;
        } else {
            orbit += 0.015;
            steer(new Vec3d(Math.cos(orbit), 0, Math.sin(orbit)), 0.10);
        }
        faceVelocity();
    }

    private void steer(Vec3d desired, double speed) {
        if (desired.lengthSquared() < 0.01) return;
        Vec3d v = desired.normalize().multiply(speed);
        setVelocity(getVelocity().multiply(0.72).add(v.multiply(0.28)));
    }

    private void faceVelocity() {
        Vec3d vel = getVelocity();
        if (vel.horizontalLength() > 0.03) {
            float yaw = (float) Math.toDegrees(MathHelper.atan2(-vel.x, vel.z));
            setYaw(yaw); this.bodyYaw = yaw; this.headYaw = yaw;
            setPitch((float) -Math.toDegrees(MathHelper.atan2(vel.y, vel.horizontalLength())));
        }
    }

    @Override protected SoundEvent getHurtSound(DamageSource source) { return SoundEvents.ENTITY_DOLPHIN_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.ENTITY_DOLPHIN_DEATH; }
    @Override public float getSoundPitch() { return 0.45f; }
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
