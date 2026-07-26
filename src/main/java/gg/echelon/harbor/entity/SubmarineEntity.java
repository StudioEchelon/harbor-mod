package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborSubmarine;
import gg.echelon.harbor.game.Pressure;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * SOUS-MARIN : véhicule 1 place. Le pilote regarde + avance = le sous-marin
 * suit son regard dans les 3 axes (comme le vol créatif sous l'eau), avec une
 * inertie douce. Air infini à bord, coque de 80 PV qui encaisse explosions,
 * requins et pression (sous 200 blocs) — à 0, elle cède : le sous-marin
 * redevient un item et le pilote se retrouve à l'eau.
 */
public class SubmarineEntity extends Entity {

    public static final float MAX_HULL = 80f;
    /** vitesse max (b/tick), marche arrière à mi-vitesse. */
    private static final double MAX_SPEED = 0.5;

    private static final TrackedData<Float> HULL =
            DataTracker.registerData(SubmarineEntity.class, TrackedDataHandlerRegistry.FLOAT);

    public SubmarineEntity(EntityType<?> type, World world) {
        super(type, world);
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        builder.add(HULL, MAX_HULL);
    }

    public float getHull() { return getDataTracker().get(HULL); }
    public void setHull(float v) { getDataTracker().set(HULL, MathHelper.clamp(v, 0f, MAX_HULL)); }

    @Override
    public void tick() {
        super.tick();
        World world = getWorld();
        if (world.isClient) return;

        Entity pilot = getFirstPassenger();
        // air infini à bord
        if (pilot instanceof LivingEntity breather) breather.setAir(breather.getMaxAir());

        boolean water = isTouchingWater();
        Vec3d vel = getVelocity();

        if (water && pilot instanceof PlayerEntity p) {
            // inputs du pilote (sync par les paquets d'input passager)
            float fwd = p.forwardSpeed;
            float side = p.sidewaysSpeed;
            Vec3d desired = Vec3d.ZERO;
            if (Math.abs(fwd) > 0.02f) {
                // avant = plein regard ; arrière = mi-vitesse
                desired = desired.add(p.getRotationVec(1f).multiply(fwd > 0 ? 1.0 : -0.5));
            }
            if (Math.abs(side) > 0.02f) {
                double yawRad = Math.toRadians(p.getYaw());
                Vec3d left = new Vec3d(Math.cos(yawRad), 0, Math.sin(yawRad));
                desired = desired.add(left.multiply(Math.signum(side) * 0.6));
            }
            if (desired.lengthSquared() > 1) desired = desired.normalize();
            desired = desired.multiply(MAX_SPEED);
            vel = vel.multiply(0.86).add(desired.multiply(0.14));   // inertie douce

            // le cap suit le regard, en souplesse
            setYaw(getYaw() + MathHelper.wrapDegrees(p.getYaw() - getYaw()) * 0.18f);
            float targetPitch = MathHelper.clamp(p.getPitch() * 0.7f, -50f, 50f);
            setPitch(getPitch() + (targetPitch - getPitch()) * 0.18f);

            // bulles d'hélice quand il pousse
            if (desired.lengthSquared() > 0.001 && this.age % 3 == 0) {
                Vec3d back = getPos().add(getRotationVec(1f).multiply(-1.4)).add(0, 0.65, 0);
                ((ServerWorld) world).spawnParticles(ParticleTypes.BUBBLE,
                        back.x, back.y, back.z, 3, 0.15, 0.15, 0.15, 0.02);
            }
        } else if (water) {
            vel = vel.multiply(0.9);          // dérive neutre, s'arrête tout seul
            setPitch(getPitch() * 0.9f);
        } else {
            vel = vel.add(0, -0.06, 0).multiply(0.98);   // hors de l'eau : ça tombe
            setPitch(getPitch() * 0.9f);
        }

        setVelocity(vel);
        move(MovementType.SELF, getVelocity());
        if (this.horizontalCollision) setVelocity(getVelocity().multiply(0.4));

        // la coque gémit dans les grandes profondeurs
        if (water && this.age % 120 == 0 && Pressure.SEA_LEVEL - getY() > 120) {
            world.playSound(null, getBlockPos(), SoundEvents.BLOCK_IRON_DOOR_OPEN,
                    SoundCategory.AMBIENT, 0.3f, 0.55f);
        }
    }

    // ── dégâts de coque ───────────────────────────────────────────────

    /** la coque encaisse (pression, chocs redirigés du pilote…). */
    public void damageHull(float amount) {
        if (getWorld().isClient || isRemoved() || amount <= 0) return;
        float h = getHull() - amount;
        if (h <= 0) { breakApart(); return; }
        setHull(h);
        getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_ANVIL_PLACE,
                SoundCategory.NEUTRAL, 0.5f, 0.55f);
        if (getWorld() instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.CRIT, getX(), getY() + 0.7, getZ(), 5, 0.6, 0.4, 0.6, 0.05);
        }
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        if (getWorld().isClient || isRemoved()) return false;
        if (source.isOf(DamageTypes.DROWN) || source.isOf(DamageTypes.IN_WALL)) return false;

        // sneak + coup à vide : on remballe le sous-marin proprement
        if (source.getAttacker() instanceof PlayerEntity p && p.isSneaking()
                && getFirstPassenger() == null) {
            ServerWorld world = (ServerWorld) getWorld();
            world.spawnEntity(new ItemEntity(world, getX(), getY() + 0.5, getZ(),
                    new ItemStack(HarborSubmarine.SUBMARINE_ITEM)));
            world.playSound(null, getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                    SoundCategory.PLAYERS, 1f, 0.9f);
            discard();
            return true;
        }

        damageHull(amount);
        return true;
    }

    /** rupture de coque : petit boum visuel, l'item retombe, le pilote descend. */
    private void breakApart() {
        ServerWorld world = (ServerWorld) getWorld();
        removeAllPassengers();
        world.spawnParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.7, getZ(), 4, 0.5, 0.4, 0.5, 0);
        world.spawnParticles(ParticleTypes.BUBBLE, getX(), getY() + 0.7, getZ(), 40, 1.0, 0.8, 1.0, 0.1);
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.NEUTRAL, 1.1f, 1.15f);
        world.playSound(null, getBlockPos(), SoundEvents.BLOCK_ANVIL_DESTROY,
                SoundCategory.NEUTRAL, 1f, 0.7f);
        world.spawnEntity(new ItemEntity(world, getX(), getY() + 0.5, getZ(),
                new ItemStack(HarborSubmarine.SUBMARINE_ITEM)));
        discard();
    }

    // ── pilotage ──────────────────────────────────────────────────────

    @Override
    public ActionResult interact(PlayerEntity player, Hand hand) {
        if (!getWorld().isClient && getFirstPassenger() == null && !player.hasVehicle()) {
            player.startRiding(this);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    protected void updatePassengerPosition(Entity passenger, PositionUpdater updater) {
        // tête au niveau du kiosque, corps caché dans la coque
        updater.accept(passenger, getX(), getY() + 0.10, getZ());
    }

    @Override
    public Vec3d updatePassengerForDismount(LivingEntity passenger) {
        return new Vec3d(getX(), getY() + 1.6, getZ());
    }

    @Override public boolean isCollidable() { return false; }
    @Override public boolean canHit() { return true; }
    @Override public boolean shouldRender(double distance) { return distance < 96 * 96; }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        if (nbt.contains("Hull")) setHull(nbt.getFloat("Hull"));
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        nbt.putFloat("Hull", getHull());
    }
}
