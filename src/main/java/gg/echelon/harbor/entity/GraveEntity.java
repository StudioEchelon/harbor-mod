package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.Graves;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.UUID;

/**
 * TOMBE FLOTTANTE — le baril-cercueil d'un joueur mort en pleine mer. Il BOBE
 * sur la houle Harbor (même {@link gg.echelon.harbor.game.Waves#height} que le
 * radeau et les débris) et dérive doucement avec le courant, jusqu'à ce que
 * son propriétaire revienne. Clic droit / coup = récupération de tout le loot
 * (délégué à {@link Graves}, qui garde le contenu et l'XP au chaud).
 *
 * <p>L'entité ne porte QUE l'identifiant de sa tombe ({@link #graveId}) : le
 * butin réel vit côté {@link Graves} (source de vérité unique, persistée), donc
 * pas de limite de 27 slots et zéro risque de désync baril/registre.</p>
 */
public class GraveEntity extends Entity {

    /** identifiant de la tombe côté {@link Graves} (persisté en NBT). */
    private UUID graveId;

    public GraveEntity(EntityType<?> type, World world) {
        super(type, world);
    }

    public void setGraveId(UUID id) { this.graveId = id; }
    public UUID graveId() { return graveId; }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        // rien à synchroniser : le client dessine juste un baril à la position
        // de l'entité (elle-même synchronisée par le tracking vanilla).
    }

    /** PERF : altitude de surface rafraîchie 1 tick sur 20 (cf. tick()). */
    private int cachedSurf = Integer.MIN_VALUE;

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        // flotte à la surface, exactement comme un débris (cf. DriftEntity#tick).
        // PERF : la tombe dérive à 0,010 b/tick — le pire ratio coût/mouvement du
        // mod. Un getTopY() toutes les 20 ticks est largement suffisant.
        if (this.age % 20 == 0 || cachedSurf == Integer.MIN_VALUE) {
            cachedSurf = getWorld().getTopY(Heightmap.Type.MOTION_BLOCKING,
                    getBlockPos().getX(), getBlockPos().getZ());
        }
        int surf = cachedSurf;
        double targetY = surf - 0.30 + gg.echelon.harbor.game.Waves.height(getWorld(), getX(), getZ()) * 0.6;
        double vy = MathHelper.clamp((targetY - getY()) * 0.12, -0.08, 0.08);

        // dérive TRÈS lente : la tombe reste globalement là où le marin a coulé
        Vec3d cur = DriftEntity.current(getWorld()).multiply(0.010);
        setVelocity(cur.x, vy, cur.z);
        move(MovementType.SELF, getVelocity());

        // lueur discrète + petites bulles pour la repérer de près
        if (!isGlowing()) setGlowing(true);
        if (this.age % 25 == 0) {
            ((ServerWorld) getWorld()).spawnParticles(ParticleTypes.SOUL_FIRE_FLAME,
                    getX(), getY() + 0.6, getZ(), 3, 0.18, 0.35, 0.18, 0.005);
        }

        // synchro registre + expiration/orphelinage (source de vérité = Graves)
        if (this.age % 20 == 0) {
            if (graveId == null || !Graves.refreshFloating(this)) discard();
        }
    }

    @Override
    public ActionResult interact(PlayerEntity player, Hand hand) {
        if (!getWorld().isClient && graveId != null) {
            Graves.claim((net.minecraft.server.network.ServerPlayerEntity) player, graveId);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        if (getWorld().isClient) return false;
        if (source.getAttacker() instanceof net.minecraft.server.network.ServerPlayerEntity pl
                && graveId != null) {
            Graves.claim(pl, graveId);
            return true;
        }
        return false;
    }

    @Override public boolean isCollidable() { return false; }
    @Override public boolean canHit() { return true; }

    @Override
    protected void readCustomDataFromNbt(NbtCompound nbt) {
        if (nbt.containsUuid("GraveId")) graveId = nbt.getUuid("GraveId");
    }

    @Override
    protected void writeCustomDataToNbt(NbtCompound nbt) {
        if (graveId != null) nbt.putUuid("GraveId", graveId);
    }
}
