package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * MURÈNE DES ÉPAVES — hostile EMBUSQUÉE. Elle se choisit un TROU (son point
 * d'ancrage, près du fond / des débris) et y reste lovée, quasi immobile
 * (état « cachée » tracké → le client la replie). Un joueur passe à moins de
 * {@link #STRIKE_RANGE} blocs : elle JAILLIT (morsure 6 + accroche qui tire
 * vers elle), puis se rétracte dans son trou et attend de nouveau.
 */
public class MorayEntity extends SeaFaunaEntity {

    private static final TrackedData<Boolean> HIDDEN =
            DataTracker.registerData(MorayEntity.class, TrackedDataHandlerRegistry.BOOLEAN);

    private static final double STRIKE_RANGE = 6.0;
    private Vec3d home;
    private int strikeTicks = 0;      // > 0 : en train de jaillir
    private int retreatCd = 0;        // repos entre deux attaques

    public MorayEntity(EntityType<? extends MorayEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createMorayAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 26)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.6)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.9);
    }

    @Override
    protected void initDataTracker(DataTracker.Builder builder) {
        super.initDataTracker(builder);
        builder.add(HIDDEN, true);
    }

    /** vraie quand lovée dans son trou (le client replie le corps). */
    public boolean isHidden() { return dataTracker.get(HIDDEN); }

    @Override
    protected void tickSea() {
        if (home == null) home = getPos();   // le trou = point de spawn
        if (retreatCd > 0) retreatCd--;

        PlayerEntity prey = (this.age + getId()) % 5 == 0 || strikeTicks > 0
                ? getWorld().getClosestPlayer(this, STRIKE_RANGE + 4) : null;
        if (prey != null && (prey.isCreative() || prey.isSpectator())) prey = null;

        if (strikeTicks > 0) {
            strikeTicks--;
            if (prey != null) {
                steer(prey.getPos().add(0, -0.2, 0).subtract(getPos()), 0.45);
                if (squaredDistanceTo(prey) < 3.0) {
                    prey.damage(getWorld().getDamageSources().mobAttack(this), 6f);
                    // l'ACCROCHE : elle tire la proie vers son trou
                    Vec3d pull = home.subtract(prey.getPos()).normalize();
                    prey.addVelocity(pull.x * 0.55, pull.y * 0.3, pull.z * 0.55);
                    prey.velocityModified = true;
                    getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_FOX_BITE,
                            SoundCategory.HOSTILE, 1f, 0.7f);
                    strikeTicks = 0;
                }
            }
            if (strikeTicks == 0) retreatCd = 70;   // repli + repos 3,5 s
            faceVelocity();
            return;
        }

        // retour au trou, puis immobilité de guet
        double distHome = getPos().distanceTo(home);
        if (distHome > 1.2) {
            dataTracker.set(HIDDEN, false);
            steer(home.subtract(getPos()), 0.20);
            faceVelocity();
        } else {
            setVelocity(getVelocity().multiply(0.6));
            if (!isHidden()) dataTracker.set(HIDDEN, true);
            // GUET : proie à portée et repos fini → JAILLISSEMENT
            if (prey != null && retreatCd == 0
                    && squaredDistanceTo(prey) < STRIKE_RANGE * STRIKE_RANGE) {
                strikeTicks = 25;
                dataTracker.set(HIDDEN, false);
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_FLOP,
                        SoundCategory.HOSTILE, 0.9f, 1.5f);
            }
        }
    }

    /** la frapper la fait sortir : elle riposte immédiatement. */
    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient && strikeTicks == 0
                && source.getAttacker() instanceof PlayerEntity) {
            strikeTicks = 25;
            retreatCd = 0;
            dataTracker.set(HIDDEN, false);
        }
        return hit;
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.INK_SAC, 1 + random.nextInt(2)));
            dropStack(new ItemStack(Items.SALMON, 1));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 10);
        }
    }
}
