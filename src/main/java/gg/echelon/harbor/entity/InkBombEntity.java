package gg.echelon.harbor.entity;

import gg.echelon.harbor.game.HarborPistols;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.FlyingItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;

import java.util.List;

/**
 * BOMBE DE CALAMAR : à l'impact, nuage d'encre dense. Tout ce qui vit dans un
 * rayon de 4 blocs (sauf le lanceur) est <b>aveuglé 4 s</b> et <b>ralenti 6 s</b>.
 * Aucun dégât, aucun bloc cassé : c'est un outil de fuite / de rupture de combat.
 *
 * <p>Rendu client : {@code FlyingItemEntityRenderer} standard (pattern
 * {@link CoconutEntity}) — l'icône de l'item suffit.</p>
 */
public class InkBombEntity extends ThrownItemEntity implements FlyingItemEntity {

    /** rayon du nuage (blocs). */
    public static final double CLOUD_RADIUS = 4.0;
    /** cécité : 4 s. */
    public static final int BLIND_TICKS = 80;
    /** lenteur : 6 s. */
    public static final int SLOW_TICKS = 120;

    public InkBombEntity(EntityType<? extends ThrownItemEntity> type, World world) {
        super(type, world);
    }

    public InkBombEntity(World world, LivingEntity owner) {
        super(HarborPistols.INK_BOMB_ENTITY, owner, world);
    }

    @Override
    protected Item getDefaultItem() {
        return HarborPistols.SQUID_BOMB != null ? HarborPistols.SQUID_BOMB : Items.INK_SAC;
    }

    /** un peu plus lourde qu'une boule de neige : elle plonge sur la cible. */
    @Override protected double getGravity() { return 0.045; }

    @Override
    protected void onCollision(HitResult hit) {
        super.onCollision(hit);
        if (!(getWorld() instanceof ServerWorld sw)) return;

        // le nuage : encre dense + fumée noire, en volume
        for (int i = 0; i < 140; i++) {
            double a = random.nextDouble() * Math.PI * 2;
            double r = Math.cbrt(random.nextDouble()) * CLOUD_RADIUS;
            double h = (random.nextDouble() - 0.35) * CLOUD_RADIUS;
            sw.spawnParticles(ParticleTypes.SQUID_INK,
                    getX() + Math.cos(a) * r, getY() + h, getZ() + Math.sin(a) * r,
                    1, 0.12, 0.12, 0.12, 0.01);
        }
        sw.spawnParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 0.5, getZ(),
                60, CLOUD_RADIUS * 0.4, 0.8, CLOUD_RADIUS * 0.4, 0.02);
        sw.playSound(null, getBlockPos(), SoundEvents.ENTITY_SQUID_SQUIRT,
                SoundCategory.PLAYERS, 1.2f, 0.7f);
        sw.playSound(null, getBlockPos(), SoundEvents.ENTITY_GENERIC_SPLASH,
                SoundCategory.PLAYERS, 0.8f, 0.6f);

        List<LivingEntity> caught = sw.getEntitiesByClass(LivingEntity.class,
                Box.of(getPos(), CLOUD_RADIUS * 2, CLOUD_RADIUS * 2, CLOUD_RADIUS * 2),
                e -> e.isAlive() && e != getOwner()
                        && e.squaredDistanceTo(this) <= CLOUD_RADIUS * CLOUD_RADIUS);
        for (LivingEntity e : caught) {
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, BLIND_TICKS, 0));
            e.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, SLOW_TICKS, 1));
        }
        discard();
    }
}
