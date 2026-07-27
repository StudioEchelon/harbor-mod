package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * MÉDUSE LUISANTE — passive, nocturne, bioluminescente (rendu plein feu côté
 * client). Elle dérive : pulsations verticales sinusoïdales + courant lent.
 * Elle n'attaque JAMAIS, mais la TOUCHER pique : 1 dégât + poison court à
 * quiconque entre en contact (y compris celui qui la frappe au corps à corps).
 */
public class JellyfishEntity extends SeaFaunaEntity {

    private double driftAngle = Math.random() * Math.PI * 2;
    private int stingCd = 0;

    public JellyfishEntity(EntityType<? extends JellyfishEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createJellyfishAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 8)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.2);
    }

    @Override
    protected void tickSea() {
        if (stingCd > 0) stingCd--;
        // pulsation : elle monte par à-coups (sinusoïde redressée), redescend doucement
        double pulse = Math.max(0, Math.sin(this.age * 0.09)) * 0.045 - 0.014;
        driftAngle += 0.003;
        setVelocity(getVelocity().multiply(0.85)
                .add(Math.cos(driftAngle) * 0.004, pulse, Math.sin(driftAngle) * 0.004));

        // PIQÛRE au contact (pas une attaque : une défense passive)
        if (stingCd == 0 && (this.age + getId()) % 5 == 0) {
            for (PlayerEntity pl : getWorld().getEntitiesByClass(PlayerEntity.class,
                    getBoundingBox().expand(0.35), p -> !p.isCreative() && !p.isSpectator())) {
                pl.damage(getWorld().getDamageSources().mobAttack(this), 1f);
                pl.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 60, 0));
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PUFFER_FISH_STING,
                        SoundCategory.NEUTRAL, 0.7f, 1.6f);
                stingCd = 30;
                break;
            }
        }
    }

    /** frapper une méduse à mains nues / au contact pique aussi. */
    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient && stingCd == 0
                && source.getAttacker() instanceof PlayerEntity pl
                && pl.squaredDistanceTo(this) < 6.5 && !pl.isCreative()) {
            pl.damage(getWorld().getDamageSources().mobAttack(this), 1f);
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 40, 0));
            stingCd = 30;
        }
        return hit;
    }

    /** encre luminescente + gelée. */
    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.GLOW_INK_SAC, 1 + random.nextInt(2)));
            if (random.nextFloat() < 0.5f) dropStack(new ItemStack(Items.SLIME_BALL));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.PECHEUR, 4);
        }
    }
}
