package gg.echelon.harbor.entity;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * SIRÉNIDE — hostile, rare, LA plus dangereuse au corps à corps. Elle CHANTE :
 * tout joueur dans {@link #SONG_RANGE} blocs est attiré LENTEMENT vers elle
 * (notes + traction douce)… sauf s'il la REGARDE (le verrou se brise tant
 * qu'elle est dans son champ de vision). Une fois la proie au contact :
 * GRIFFES — 9 dégâts, enchaînement rapide (~1 s), parmi les attaques les plus
 * fortes du jeu. Toute la défense consiste à lui faire face.
 */
public class SirenidEntity extends SeaFaunaEntity {

    private static final double SONG_RANGE = 16.0;
    /** cos du demi-angle : la proie « regarde » la sirène si dot > 0.5 (~60°). */
    private static final double LOOK_DOT = 0.5;

    private double swayAngle = Math.random() * Math.PI * 2;
    private int clawCd = 0;

    public SirenidEntity(EntityType<? extends SirenidEntity> type, World world) {
        super(type, world);
        this.experiencePoints = 16;
    }

    public static DefaultAttributeContainer.Builder createSirenidAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 36)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.5)
                .add(EntityAttributes.GENERIC_FOLLOW_RANGE, 32)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.5);
    }

    @Override
    protected void tickSea() {
        if (clawCd > 0) clawCd--;

        // ondulation sur place : elle chante, elle n'a pas besoin de chasser
        swayAngle += 0.02;
        setVelocity(getVelocity().multiply(0.8)
                .add(Math.cos(swayAngle) * 0.006, Math.sin(this.age * 0.045) * 0.006,
                        Math.sin(swayAngle) * 0.006));

        boolean sang = false;
        for (PlayerEntity pl : getWorld().getEntitiesByClass(PlayerEntity.class,
                getBoundingBox().expand(SONG_RANGE),
                p -> !p.isCreative() && !p.isSpectator() && p.isTouchingWater())) {

            double d2 = squaredDistanceTo(pl);
            // GRIFFES : 9 dégâts, enchaînement rapide — le vrai danger
            if (d2 < 4.5 && clawCd == 0) {
                pl.damage(getWorld().getDamageSources().mobAttack(this), 9f);
                Vec3d kb = pl.getPos().subtract(getPos()).normalize();
                pl.addVelocity(kb.x * 0.3, 0.1, kb.z * 0.3);
                pl.velocityModified = true;
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP,
                        SoundCategory.HOSTILE, 1f, 0.6f);
                getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_ELDER_GUARDIAN_HURT,
                        SoundCategory.HOSTILE, 0.8f, 1.7f);
                clawCd = 20;   // ~1 s : enchaînement rapide
                continue;
            }

            // LE CHANT : attirance lente… brisée si la proie la REGARDE
            Vec3d toSiren = getEyePos().subtract(pl.getEyePos()).normalize();
            boolean looking = pl.getRotationVec(1f).dotProduct(toSiren) > LOOK_DOT;
            if (!looking) {
                pl.addVelocity(toSiren.x * 0.028, toSiren.y * 0.020, toSiren.z * 0.028);
                pl.velocityModified = true;
                sang = true;
            }
        }

        // notes de chant (visibles : on peut la localiser au son/aux particules)
        if ((this.age % 20 == 0) && getWorld() instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.NOTE, getX(), getY() + 1.2, getZ(),
                    sang ? 3 : 1, 0.5, 0.4, 0.5, 1.0);
            if (this.age % 60 == 0) {
                getWorld().playSound(null, getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                        SoundCategory.HOSTILE, 1.4f, 0.7f);
            }
        }
        faceVelocity();
    }

    /** loot précieux — à la hauteur du danger. */
    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.PRISMARINE_CRYSTALS, 2 + random.nextInt(3)));
            if (random.nextFloat() < 0.30f) dropStack(new ItemStack(Items.NAUTILUS_SHELL));
            if (random.nextFloat() < 0.05f) dropStack(new ItemStack(Items.HEART_OF_THE_SEA));
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.CHASSEUR, 25);
        }
    }
}
