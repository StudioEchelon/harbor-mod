package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.ZirconElement;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;

import java.util.HashSet;
import java.util.Set;

/**
 * PROJECTILE ÉLÉMENTAIRE ZIRCON — utilisé par l'arc {@code zircon_bow} ET le
 * bâton {@code zircon_staff} (mêmes 3 comportements, params différents selon
 * l'émetteur). Rendu client : icône en vol ({@link FlyingItemEntity}, comme
 * {@link CoconutEntity}/{@link TripleBobberEntity}) — PAS de beam/mesh dédié,
 * c'est un placeholder (item vanilla qui tournoie) en attendant les vraies
 * textures/effets zircon. La trajectoire MAGIE est quasi plate (gravité ~0)
 * pour lire comme un "rayon" ; un panache de particules la souligne à chaque
 * tick pour simuler un beam sans moteur de rendu dédié.
 *
 * <p>Thème MAGIE = perce (ne se détruit pas au premier impact d'entité, jusqu'à
 * {@link #pierceLeft}). Thème FEU = enflamme (3 s cible + mini zone au sol).
 * Thème GLACE = Lenteur (3 s) + petit AOE (2 blocs) autour de l'impact.</p>
 */
public class ZirconBoltEntity extends ThrownItemEntity implements FlyingItemEntity {

    private static final TrackedData<Byte> ELEMENT =
            DataTracker.registerData(ZirconBoltEntity.class, TrackedDataHandlerRegistry.BYTE);

    private float damage = 4.0f;
    private int pierceLeft = 0;
    private final Set<Integer> alreadyHit = new HashSet<>();

    public ZirconBoltEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public ZirconBoltEntity(World world, LivingEntity owner, ZirconElement.El element, float damage, int pierce) {
        super(gg.echelon.harbor.Harbor.ZIRCON_BOLT, owner, world);
        setElement(element);
        this.damage = damage;
        this.pierceLeft = pierce;
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(ELEMENT, (byte) ZirconElement.El.FIRE.ordinal());
    }

    public void setElement(ZirconElement.El el) {
        dataTracker.set(ELEMENT, (byte) el.ordinal());
    }

    public ZirconElement.El element() {
        byte b = dataTracker.get(ELEMENT);
        ZirconElement.El[] vals = ZirconElement.El.values();
        return vals[b >= 0 && b < vals.length ? b : 0];
    }

    @Override
    protected Item getDefaultItem() {
        return switch (element()) {
            case FIRE -> Items.FIRE_CHARGE;
            case ICE -> Items.SNOWBALL;
            case MAGIC -> Items.ENDER_PEARL;
        };
    }

    /** magie = quasi plat (effet "rayon") ; glace/feu = légère parabole. */
    @Override
    protected double getGravity() {
        return element() == ZirconElement.El.MAGIC ? 0.0 : 0.03;
    }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;
        if (element() == ZirconElement.El.MAGIC && getWorld() instanceof ServerWorld sw) {
            // panache de particules le long du trajet = simule un "rayon" sans beam dédié.
            sw.spawnParticles(ParticleTypes.END_ROD, getX(), getY(), getZ(), 2, 0.02, 0.02, 0.02, 0.01);
        }
        if (this.age > 100) discard();
    }

    @Override
    protected void onEntityHit(EntityHitResult hit) {
        Entity victim = hit.getEntity();
        if (getWorld().isClient) return;
        if (!alreadyHit.add(victim.getId())) return; // déjà touché (perce magie) — pas de multi-hit

        victim.damage(getDamageSources().thrown(this, getOwner()), damage);
        applyElementEffect(victim);

        if (element() == ZirconElement.El.MAGIC && pierceLeft > 0) {
            pierceLeft--;
            return; // continue sa route, ne se détruit pas
        }
        discard();
        impactFx();
    }

    private void applyElementEffect(Entity victim) {
        switch (element()) {
            case FIRE -> {
                victim.setOnFireFor(3);
                if (getWorld() instanceof ServerWorld sw) {
                    sw.spawnParticles(ParticleTypes.FLAME, victim.getX(), victim.getY() + 0.5, victim.getZ(),
                            10, 0.3, 0.3, 0.3, 0.02);
                }
            }
            case ICE -> {
                if (victim instanceof LivingEntity le) {
                    le.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 60, 1));
                }
                if (getWorld() instanceof ServerWorld sw) {
                    Box aoe = victim.getBoundingBox().expand(2.0);
                    for (LivingEntity le : sw.getEntitiesByClass(LivingEntity.class, aoe,
                            e -> e != getOwner() && e.isAlive())) {
                        le.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 40, 0));
                    }
                    sw.spawnParticles(ParticleTypes.SNOWFLAKE, victim.getX(), victim.getY() + 0.5, victim.getZ(),
                            14, 0.4, 0.4, 0.4, 0.02);
                }
            }
            case MAGIC -> {
                if (getWorld() instanceof ServerWorld sw) {
                    sw.spawnParticles(ParticleTypes.END_ROD, victim.getX(), victim.getY() + 0.5, victim.getZ(),
                            8, 0.2, 0.2, 0.2, 0.01);
                }
            }
        }
    }

    @Override
    protected void onCollision(HitResult hitResult) {
        super.onCollision(hitResult);
        if (getWorld().isClient) return;
        if (hitResult instanceof EntityHitResult) return; // géré par onEntityHit
        discard();
        impactFx();
    }

    private void impactFx() {
        if (!(getWorld() instanceof ServerWorld sw)) return;
        SoundCategory cat = SoundCategory.PLAYERS;
        switch (element()) {
            case FIRE -> sw.playSound(null, getX(), getY(), getZ(), SoundEvents.ENTITY_GENERIC_BURN, cat, 0.8f, 1.2f);
            case ICE -> sw.playSound(null, getX(), getY(), getZ(), SoundEvents.BLOCK_GLASS_BREAK, cat, 0.7f, 1.4f);
            case MAGIC -> sw.playSound(null, getX(), getY(), getZ(), SoundEvents.ENTITY_ENDER_EYE_DEATH, cat, 0.6f, 1.3f);
        }
    }
}
