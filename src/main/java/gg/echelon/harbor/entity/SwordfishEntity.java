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
 * ESPADON — neutre, le plus RAPIDE de l'océan. Il croise en lignes droites
 * élégantes. PROVOQUÉ, il prend du champ, s'aligne, puis TRANSPERCE : charge
 * rectiligne à pleine vitesse, dégâts PERÇANTS (moitié des dégâts infligés en
 * ignorant l'armure via generic damage) + traversée (il ressort de l'autre
 * côté). Trois passes maximum, puis il se lasse et repart.
 */
public class SwordfishEntity extends SeaFaunaEntity {

    private double cruiseAngle = Math.random() * Math.PI * 2;
    private PlayerEntity target;
    private int angerPasses = 0;      // passes restantes
    private int phase = 0;            // 0 = repositionnement, 1 = charge
    private int phaseTicks = 0;
    private int hitCd = 0;
    private Vec3d chargeDir = Vec3d.ZERO;

    public SwordfishEntity(EntityType<? extends SwordfishEntity> type, World world) {
        super(type, world);
    }

    public static DefaultAttributeContainer.Builder createSwordfishAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.GENERIC_MAX_HEALTH, 22)
                .add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.9)
                .add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.4);
    }

    @Override
    protected void tickSea() {
        if (hitCd > 0) hitCd--;

        if (target != null && (!target.isAlive() || target.isCreative()
                || target.isSpectator() || squaredDistanceTo(target) > 48 * 48)) {
            target = null; angerPasses = 0;
        }

        if (target != null && angerPasses > 0) {
            phaseTicks++;
            if (phase == 0) {
                // il prend du champ (~12 blocs) puis s'aligne
                Vec3d away = getPos().subtract(target.getPos());
                if (away.length() < 11 && phaseTicks < 70) {
                    steer(away.add(0, 0.1, 0), 0.30);
                } else {
                    phase = 1; phaseTicks = 0;
                    chargeDir = target.getEyePos().add(0, -0.6, 0).subtract(getPos()).normalize();
                    getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_DOLPHIN_ATTACK,
                            SoundCategory.NEUTRAL, 1f, 1.4f);
                }
            } else {
                // CHARGE rectiligne, plein régime — il TRAVERSE
                setVelocity(getVelocity().multiply(0.5).add(chargeDir.multiply(0.55)));
                if (getWorld() instanceof ServerWorld sw) {
                    sw.spawnParticles(ParticleTypes.BUBBLE, getX(), getY(), getZ(),
                            2, 0.1, 0.1, 0.1, 0.02);
                }
                if (hitCd == 0 && squaredDistanceTo(target) < 3.2) {
                    // PERÇANT : moitié mob (armure), moitié generic (la traverse)
                    target.damage(getWorld().getDamageSources().mobAttack(this), 4f);
                    target.damage(getWorld().getDamageSources().generic(), 3f);
                    target.addVelocity(chargeDir.x * 0.4, 0.1, chargeDir.z * 0.4);
                    target.velocityModified = true;
                    getWorld().playSound(null, getBlockPos(), SoundEvents.ENTITY_PLAYER_ATTACK_CRIT,
                            SoundCategory.NEUTRAL, 1f, 0.8f);
                    hitCd = 30;
                    endPass();
                } else if (phaseTicks > 30) {
                    endPass();   // raté : il est déjà loin derrière
                }
            }
            faceVelocity();
            return;
        }

        // croisière : longues lignes droites, virages francs
        if ((this.age + getId()) % 90 == 0) cruiseAngle = random.nextDouble() * Math.PI * 2;
        steer(new Vec3d(Math.cos(cruiseAngle), Math.sin(this.age * 0.02) * 0.08,
                Math.sin(cruiseAngle)), 0.16);
        faceVelocity();
    }

    private void endPass() {
        phase = 0; phaseTicks = 0;
        if (--angerPasses <= 0) target = null;   // trois passes puis il se lasse
    }

    @Override
    public boolean damage(DamageSource source, float amount) {
        boolean hit = super.damage(source, amount);
        if (hit && !getWorld().isClient && source.getAttacker() instanceof PlayerEntity pl
                && !pl.isCreative()) {
            target = pl;
            angerPasses = 3;
            phase = 0; phaseTicks = 0;
        }
        return hit;
    }

    @Override
    public void onDeath(DamageSource source) {
        super.onDeath(source);
        if (!getWorld().isClient) {
            dropStack(new ItemStack(Items.COD, 2 + random.nextInt(2)));
            if (random.nextFloat() < 0.35f) dropStack(new ItemStack(Items.BONE, 1)); // rostre
            grantJobXp(source, gg.echelon.harbor.game.Jobs.Job.PECHEUR, 10);
        }
    }
}
