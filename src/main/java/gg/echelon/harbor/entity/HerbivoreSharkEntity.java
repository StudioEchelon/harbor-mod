package gg.echelon.harbor.entity;

import net.minecraft.block.BlockState;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * REQUIN VÉGÉTARIEN — neutre tant qu'on ne le voit pas : il broute le kelp
 * (mange un bloc de temps en temps, comme {@link SharkEntity} croque la
 * coque). Dès qu'il vous VOIT (ligne de vue directe + {@link #SIGHT_RANGE}
 * blocs), il devient agressif et attaque comme un requin classique jusqu'à
 * ce que la cible s'éloigne. Plus trapu et vert pour le distinguer du requin
 * classique. Cap RARE (1-2 par zone) — voir {@code HarborFaunaSpawner}.
 */
public class HerbivoreSharkEntity extends HostileEntity {

    private static final double SIGHT_RANGE = 12.0;
    private static final double ABANDON_DIST = 24;

    private double orbit = Math.random() * Math.PI * 2;
    private int grazeCd = 100 + (int) (Math.random() * 200);
    private int biteCd = 0;
    private Vec3d aggroOrigin = null;
    private PlayerEntity cachedTarget;

    public HerbivoreSharkEntity(EntityType<? extends HostileEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 9;
    }

    @Override protected void initGoals() {}

    public static DefaultAttributeContainer.Builder createHerbivoreSharkAttributes() {
        return HostileEntity.createHostileAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 26)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.45)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 24);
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
            dropStack(new ItemStack(gg.echelon.harbor.HarborFoods.RAW_SHARK_MEAT, 1 + random.nextInt(2)));
            if (random.nextFloat() < 0.6f) dropStack(new ItemStack(Items.KELP, 1 + random.nextInt(3)));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (!isTouchingWater()) { setVelocity(getVelocity().multiply(0.96)); return; }
        if (biteCd > 0) biteCd--;
        if (grazeCd > 0) grazeCd--;

        if (this.age % 5 == 0 || cachedTarget == null) {
            cachedTarget = getWorld().getClosestPlayer(this, 32);
        }
        PlayerEntity target = cachedTarget;
        if (target != null && (!target.isAlive() || target.isRemoved()
                || target.isCreative() || target.isSpectator())) target = null;

        boolean sees = target != null
                && squaredDistanceTo(target) < SIGHT_RANGE * SIGHT_RANGE
                && canSee(target);

        if (target == null) {
            if (this.age % 100 == 0 && getWorld().getClosestPlayer(this, 64) == null) { discard(); return; }
        }

        if (sees || aggroOrigin != null) {
            if (sees && aggroOrigin == null) {
                aggroOrigin = target.getPos();
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                        SoundCategory.HOSTILE, 0.8f, 0.7f);
            }
            if (target == null || target.getPos().distanceTo(aggroOrigin) > ABANDON_DIST) {
                aggroOrigin = null;
            } else {
                tickHunt(target);
                faceVelocity();
                return;
            }
        }

        // PAISIBLE : broute le kelp / erre
        orbit += 0.014;
        steer(new Vec3d(Math.cos(orbit), 0, Math.sin(orbit)), 0.10);
        faceVelocity();
        if (grazeCd == 0 && this.age % 20 == 0) tryGraze();
    }

    private void tickHunt(PlayerEntity target) {
        steer(target.getPos().add(0, -0.3, 0).subtract(getPos()), 0.42);
        if (biteCd == 0 && squaredDistanceTo(target) < 3.2) {
            target.damage(getWorld().getDamageSources().mobAttack(this), 6f);
            Vec3d kb = target.getPos().subtract(getPos()).normalize();
            target.addVelocity(kb.x * 0.5, 0.25, kb.z * 0.5);
            target.velocityModified = true;
            biteCd = 45;
        }
    }

    /** grignote un bloc de kelp/algue à proximité (jamais de bloc du raft). */
    private void tryGraze() {
        ServerWorld world = (ServerWorld) getWorld();
        BlockPos base = getBlockPos();
        for (int tries = 0; tries < 8; tries++) {
            BlockPos p = base.add(random.nextInt(7) - 3, random.nextInt(3) - 1, random.nextInt(7) - 3);
            BlockState s = world.getBlockState(p);
            if (s.isIn(BlockTags.WOOL) ) continue; // garde-fou : rien de fabriqué
            if (s.isOf(net.minecraft.block.Blocks.KELP) || s.isOf(net.minecraft.block.Blocks.KELP_PLANT)
                    || s.isOf(net.minecraft.block.Blocks.SEAGRASS) || s.isOf(net.minecraft.block.Blocks.TALL_SEAGRASS)) {
                world.breakBlock(p, false, this);
                world.playSound(null, p, SoundEvents.ENTITY_FOX_BITE, SoundCategory.NEUTRAL, 1f, 1.2f);
                grazeCd = 200 + random.nextInt(300);
                return;
            }
        }
        grazeCd = 120;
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
    @Override public float getSoundPitch() { return 0.8f; }
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return source.isOf(net.minecraft.entity.damage.DamageTypes.DROWN) || super.isInvulnerableTo(source);
    }
}
