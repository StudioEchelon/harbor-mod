package gg.echelon.harbor.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * MINE MARINE : boule noire à pointes qui flotte entre deux eaux. Bip rouge
 * de plus en plus pressé quand on approche — contact = explosion SÉVÈRE.
 * Une flèche ou un coup de loin la fait sauter sans risque.
 */
public class MineEntity extends Entity {

    public MineEntity(EntityType<?> type, World world) { super(type, world); }

    @Override protected void initDataTracker(DataTracker.Builder builder) {}

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        // flotte juste sous la surface, tangue avec la houle
        int surf = getWorld().getTopY(Heightmap.Type.MOTION_BLOCKING, getBlockPos().getX(), getBlockPos().getZ());
        double targetY = surf - 0.55 + gg.echelon.harbor.game.Waves.height(getWorld(), getX(), getZ()) * 0.4;
        double vy = MathHelper.clamp((targetY - getY()) * 0.08, -0.05, 0.05);
        setVelocity(0, vy, 0);
        move(MovementType.SELF, getVelocity());

        PlayerEntity near = getWorld().getClosestPlayer(this, 9);
        double d = near != null ? near.distanceTo(this) : 99;

        // bip d'alerte : accélère en approche
        int beepEvery = d < 3 ? 10 : d < 6 ? 20 : 40;
        if (near != null && this.age % beepEvery == 0) {
            getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(),
                    SoundCategory.HOSTILE, 0.8f, d < 3 ? 1.9f : 1.4f);
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.DUST_PLUME,
                    getX(), getY() + 0.6, getZ(), 2, 0.05, 0.05, 0.05, 0.01);
        }

        // contact : joueur, monture, ou raft qui passe dessus
        boolean touched = !getWorld().getOtherEntities(this, getBoundingBox().expand(0.9),
                e -> e instanceof PlayerEntity || e instanceof RaftEntity).isEmpty();
        if (touched) explode();

        if (this.age > 20 * 60 * 8 && getWorld().getClosestPlayer(this, 120) == null) discard();
    }

    private void explode() {
        if (isRemoved()) return;
        ServerWorld world = (ServerWorld) getWorld();
        discard();
        world.createExplosion(this, getX(), getY(), getZ(), 2.4f, World.ExplosionSourceType.NONE);
        // dégâts SÉVÈRES au-delà du souffle vanilla
        for (PlayerEntity pl : world.getEntitiesByClass(PlayerEntity.class,
                getBoundingBox().expand(4), e -> true)) {
            double dist = pl.distanceTo(this);
            float dmg = (float) Math.max(4, 14 - dist * 2.5);
            pl.damage(world.getDamageSources().explosion(null, this), dmg);
        }
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY(), getZ(), 1, 0, 0, 0, 0);
        world.spawnParticles(ParticleTypes.SPLASH, getX(), getY() + 0.5, getZ(), 80, 2.5, 1, 2.5, 0.3);
        world.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                SoundCategory.HOSTILE, 1.4f, 0.8f);
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        // déclenchée à distance = désamorçage sportif
        if (!getWorld().isClient) explode();
        return true;
    }

    @Override public boolean canHit() { return true; }
    @Override public boolean isCollidable() { return false; }
    @Override protected void readCustomDataFromNbt(NbtCompound nbt) {}
    @Override protected void writeCustomDataToNbt(NbtCompound nbt) {}
}
