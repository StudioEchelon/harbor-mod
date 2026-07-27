package gg.echelon.harbor.game;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * IMMOBILISATION AU FILET (fusil à filet {@link gg.echelon.harbor.item.NetShotgunItem}).
 *
 * <p>Le « gel » de {@link Moderation} est réservé aux joueurs (set d'UUID +
 * téléport chaque tick) — pour les MOBS on tient ici une petite map
 * entité → ticks restants : vélocité annulée chaque tick (la gravité reste),
 * Slowness VI + Jump Boost négatif (aucun saut possible, joueurs compris),
 * et particules de fil blanches pendant toute la prise.</p>
 *
 * <p>Ne tourne que s'il y a au moins une entité piégée (map vide = no-op).</p>
 */
public final class NetTrap {

    private NetTrap() {}

    /** fil blanc cassé (crème, cohérent DA). */
    private static final DustParticleEffect THREAD =
            new DustParticleEffect(new Vector3f(0.95f, 0.93f, 0.88f), 0.9f);

    /** entité piégée → ticks restants (transient, jamais persisté). */
    private static final Map<LivingEntity, int[]> TRAPPED = new HashMap<>();

    public static void init() {
        Perf.tick("net-trap", srv -> {
            if (TRAPPED.isEmpty()) return;
            for (Iterator<Map.Entry<LivingEntity, int[]>> it = TRAPPED.entrySet().iterator(); it.hasNext(); ) {
                var en = it.next();
                LivingEntity e = en.getKey();
                if (!e.isAlive() || --en.getValue()[0] <= 0) { it.remove(); continue; }
                // cloué au sol : plus aucun déplacement horizontal, la chute reste
                Vec3d v = e.getVelocity();
                e.setVelocity(0, Math.min(0, v.y), 0);
                e.velocityModified = true;
                if (e.getWorld() instanceof ServerWorld w && en.getValue()[0] % 4 == 0) {
                    w.spawnParticles(THREAD, e.getX(), e.getBodyY(0.5), e.getZ(),
                            6, e.getWidth() * 0.45, e.getHeight() * 0.35, e.getWidth() * 0.45, 0.0);
                }
            }
        });
    }

    /** piège la cible {@code ticks} ticks : immobile, sans saut, enrubannée. */
    public static void trap(ServerWorld world, LivingEntity victim, int ticks) {
        victim.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS,
                ticks, 5, false, false, true));          // Slowness VI (−90 %)
        victim.addStatusEffect(new StatusEffectInstance(StatusEffects.JUMP_BOOST,
                ticks, -6, false, false, true));         // vélocité de saut ≤ 0 : pas de saut
        victim.setVelocity(Vec3d.ZERO);
        victim.velocityModified = true;
        TRAPPED.put(victim, new int[]{ticks});
        // le filet claque + toile qui s'enroule
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                SoundEvents.ENTITY_FISHING_BOBBER_THROW, SoundCategory.PLAYERS, 1.0f, 0.6f);
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                SoundEvents.BLOCK_WOOL_PLACE, SoundCategory.PLAYERS, 1.0f, 0.7f);
        world.spawnParticles(THREAD, victim.getX(), victim.getBodyY(0.5), victim.getZ(),
                24, victim.getWidth() * 0.5, victim.getHeight() * 0.4, victim.getWidth() * 0.5, 0.02);
    }
}
