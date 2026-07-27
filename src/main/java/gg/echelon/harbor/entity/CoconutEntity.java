package gg.echelon.harbor.entity;

import gg.echelon.harbor.HarborFoods;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ItemStackParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.World;

/**
 * NOIX DE COCO LANCÉE : lourde, trajectoire qui plonge, éclate en deux moitiés
 * à l'impact. Sur la tête ça assomme (nausée + lenteur) — c'est ridicule, pas
 * une arme sérieuse. Dans l'eau elle FLOTTE et se laisse repêcher.
 *
 * Toute la logique (dégâts, cassage, drops) est côté serveur.
 */
public class CoconutEntity extends ThrownItemEntity implements FlyingItemEntity {

    /** ticks passés à flotter avant de redevenir un item ramassable. */
    private int floatTicks = 0;

    public CoconutEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public CoconutEntity(World world, LivingEntity owner) {
        super(gg.echelon.harbor.Harbor.COCONUT_PROJECTILE, owner, world);
    }

    @Override protected Item getDefaultItem() {
        return HarborFoods.WHOLE_COCONUT != null ? HarborFoods.WHOLE_COCONUT : Items.APPLE;
    }

    /** plus lourd qu'une boule de neige : ça pique du nez. */
    @Override protected double getGravity() { return 0.055; }

    @Override
    public void tick() {
        super.tick();
        if (getWorld().isClient) return;

        if (isTouchingWater()) {
            // flottaison : on freine, on remonte doucement, on ne casse pas
            setVelocity(getVelocity().multiply(0.6, 0.0, 0.6).add(0, 0.035, 0));
            velocityDirty = true;
            if (++floatTicks > 40) {
                dropWhole();
                return;
            }
        } else {
            floatTicks = 0;
        }
        if (this.age > 400) dropWhole();
    }

    @Override
    protected void onEntityHit(EntityHitResult hit) {
        super.onEntityHit(hit);
        if (getWorld().isClient) return;
        Entity victim = hit.getEntity();
        victim.damage(getDamageSources().thrown(this, getOwner()), 3.0f);
        if (victim instanceof LivingEntity le) {
            // coup sur le crâne : la coco tape au-dessus des yeux
            double headY = le.getY() + le.getStandingEyeHeight();
            if (getY() >= headY - 0.15) {
                le.addStatusEffect(new StatusEffectInstance(StatusEffects.NAUSEA, 90, 0));
                le.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 50, 1));
                getWorld().playSound(null, le.getX(), le.getY(), le.getZ(),
                        SoundEvents.BLOCK_WOOD_HIT, SoundCategory.PLAYERS, 1.1f, 0.6f);
            }
        }
    }

    @Override
    protected void onCollision(HitResult hitResult) {
        super.onCollision(hitResult);
        if (!getWorld().isClient) crack();
    }

    /** la coque craque : particules, son sec, et deux moitiés à ramasser. */
    private void crack() {
        if (isRemoved()) return;
        ServerWorld world = (ServerWorld) getWorld();
        world.spawnParticles(new ItemStackParticleEffect(ParticleTypes.ITEM, getStack()),
                getX(), getY(), getZ(), 12, 0.15, 0.15, 0.15, 0.05);
        world.playSound(null, getX(), getY(), getZ(), SoundEvents.BLOCK_BAMBOO_BREAK,
                SoundCategory.NEUTRAL, 1.0f, 0.7f);
        world.playSound(null, getX(), getY(), getZ(), SoundEvents.BLOCK_WOOD_BREAK,
                SoundCategory.NEUTRAL, 0.8f, 1.5f);
        dropStack(new ItemStack(HarborFoods.COCONUT, 2));
        if (random.nextFloat() < 0.35f) dropStack(new ItemStack(HarborFoods.COCONUT_MILK, 1));
        discard();
    }

    /** repêchée au harpon : la noix entière, comme une flottaison finie. */
    public void retrieveWhole() { dropWhole(); }

    /** repêchée intacte (flottaison ou fin de vie). */
    private void dropWhole() {
        if (isRemoved()) return;
        dropStack(new ItemStack(HarborFoods.WHOLE_COCONUT, 1));
        discard();
    }
}
