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

        // amorcée par le harpon : mèche ~0,5 s puis boum à distance (déminage risqué)
        if (hookFuse > 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SMOKE,
                    getX(), getY() + 0.6, getZ(), 2, 0.05, 0.1, 0.05, 0.01);
            if (--hookFuse == 0) { explode(); return; }
        }

        // flotte juste sous la surface, tangue avec la houle.
        // PERF : getTopY() est un accès heightmap/chunk. La mine dérive de
        // 0,05 b/tick au maximum : rafraîchir la surface 1 tick sur 5 ne change
        // rien visuellement et divise par 5 le coût.
        if (this.age % 5 == 0 || cachedSurf == Integer.MIN_VALUE) {
            cachedSurf = getWorld().getTopY(Heightmap.Type.MOTION_BLOCKING,
                    getBlockPos().getX(), getBlockPos().getZ());
        }
        double targetY = cachedSurf - 0.55 + gg.echelon.harbor.game.Waves.height(getWorld(), getX(), getZ()) * 0.4;
        double vy = MathHelper.clamp((targetY - getY()) * 0.08, -0.05, 0.05);
        setVelocity(0, vy, 0);
        move(MovementType.SELF, getVelocity());

        // PERF : idem, le balayage des joueurs du monde ne change pas en 0,25 s.
        if (this.age % 5 == 0) cachedNear = getWorld().getClosestPlayer(this, 9);
        PlayerEntity near = cachedNear;
        if (near != null && (!near.isAlive() || near.isRemoved())) near = null;
        double d = near != null ? near.distanceTo(this) : 99;

        // bip d'alerte : accélère en approche
        int beepEvery = d < 3 ? 10 : d < 6 ? 20 : 40;
        if (near != null && this.age % beepEvery == 0) {
            getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(),
                    SoundCategory.HOSTILE, 0.8f, d < 3 ? 1.9f : 1.4f);
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.DUST_PLUME,
                    getX(), getY() + 0.6, getZ(), 2, 0.05, 0.05, 0.05, 0.01);
        }

        // contact : joueur, monture, ou raft qui passe dessus.
        // PERF : le scan d'entités chaque tick ne se justifie que si quelqu'un est
        // tout près ; sinon 1 tick sur 5 suffit largement (un raft dérive à ~1 b/s,
        // il ne peut pas « sauter » la mine en 0,25 s). Même comportement joueur.
        if (near != null || this.age % 5 == 0) {
            boolean touched = !getWorld().getOtherEntities(this, getBoundingBox().expand(0.9),
                    e -> e instanceof PlayerEntity).isEmpty();
            if (touched) explode();
        }

        // PERF : sans le « % 100 », passé 8 min une mine faisait un SECOND
        // balayage complet des joueurs à CHAQUE tick, à vie, tant qu'un joueur
        // restait dans les 120 blocs.
        if (this.age > 20 * 60 * 8 && this.age % 100 == 0
                && getWorld().getClosestPlayer(this, 120) == null) discard();
    }

    /** PERF : surface et joueur proche rafraîchis 1 tick sur 5 (cf. tick()). */
    private int cachedSurf = Integer.MIN_VALUE;
    private PlayerEntity cachedNear;

    /** mèche du harpon (ticks) — 0 = inerte. */
    private int hookFuse;

    /** accrochée par le crochet du raft : bip d'alarme, boum ~0,5 s plus tard. */
    public void igniteByHook() {
        if (hookFuse > 0 || getWorld().isClient) return;
        hookFuse = 10;
        getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_NOTE_BLOCK_BIT.value(),
                SoundCategory.HOSTILE, 1f, 2f);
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
        // déclenchée à distance = désamorçage sportif.
        // BUG : on renvoyait true même côté client (où explode() n'est jamais
        // appelé), ce qui faisait croire au moteur que le dégât avait été pris.
        if (getWorld().isClient) return false;
        explode();
        return true;
    }

    @Override public boolean canHit() { return true; }
    @Override public boolean isCollidable() { return false; }
    @Override protected void readCustomDataFromNbt(NbtCompound nbt) {}
    @Override protected void writeCustomDataToNbt(NbtCompound nbt) {}
}
