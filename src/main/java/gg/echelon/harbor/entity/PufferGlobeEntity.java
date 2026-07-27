package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * POISSON-GLOBE — neutre. Petit poisson rond qui vaque ; dès qu'un joueur
 * approche (&lt; 4 blocs), il SE GONFLE (état trackée → le client scale le
 * modèle). Gonflé, le TOUCHER empoisonne (2 dégâts + poison) ; il se dégonfle
 * ~4 s après le départ de la menace. Il n'attaque jamais le premier.
 */
public class PufferGlobeEntity extends SeaFaunaEntity {

    private static final TrackedData<Boolean> INFLATED =
            DataTracker.registerData(PufferGlobeEntity.class, TrackedDataHandlerRegistry.BOOLEAN);

    private double wanderAngle = Math.random() * Math.PI * 2;
    private int deflateDelay = 0;
    private int stingCd = 0;

    public PufferGlobeEntity(EntityType<? extends PufferGlobeEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createPufferAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 10)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.35);
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(INFLATED, false);
    }

    public boolean isInflated() { return dataTracker.get(INFLATED); }

    @Override
    protected void tickSea() {
        if (stingCd > 0) stingCd--;

        PlayerEntity near = (this.age + getId()) % 5 == 0
                ? getWorld().getClosestPlayer(this, 4) : null;
        if (near != null && !near.isCreative() && !near.isSpectator()) {
            if (!isInflated()) {
                dataTracker.set(INFLATED, true);
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PUFFER_FISH_BLOW_UP,
                        SoundCategory.NEUTRAL, 1f, 1f);
            }
            deflateDelay = 80;   // 4 s après la dernière alerte
        } else if (isInflated() && deflateDelay > 0 && --deflateDelay == 0) {
            dataTracker.set(INFLATED, false);
            getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PUFFER_FISH_BLOW_OUT,
                    SoundCategory.NEUTRAL, 1f, 1f);
        }

        // gonflé : piquants — contact = poison
        if (isInflated() && stingCd == 0 && (this.age + getId()) % 4 == 0) {
            for (PlayerEntity pl : getWorld().getEntitiesByClass(PlayerEntity.class,
                    getBoundingBox().expand(0.4), p -> !p.isCreative() && !p.isSpectator())) {
                pl.damage(getWorld().getDamageSources().mobAttack(this), 2f);
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 100, 0));
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PUFFER_FISH_STING,
                        SoundCategory.NEUTRAL, 1f, 1f);
                stingCd = 25;
                break;
            }
        }

        // gonflé, il nage mal : il dérive. Dégonflé : petit poisson vif.
        if (isInflated()) {
            setVelocity(getVelocity().multiply(0.85).add(0, Math.sin(this.age * 0.05) * 0.004, 0));
        } else {
            wanderAngle += 0.014;
            steer(new Vec3d(Math.cos(wanderAngle), Math.sin(this.age * 0.04) * 0.15,
                    Math.sin(wanderAngle)), 0.075);
        }
        faceVelocity();
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.PUFFERFISH));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.PECHEUR, 5);
        }
    }
}
