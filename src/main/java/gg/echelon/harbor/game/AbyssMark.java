package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * LA MARQUE DES ABYSSES — l'effet signature du PHARE D'OMBRE
 * ({@link gg.echelon.harbor.block.DarkBeaconBlockEntity}).
 *
 * <p>Le rayon du phare d'ombre ne tue pas : il <b>désigne</b>. Tant qu'une cible
 * est marquée, elle subit <b>+{@link #AMPLIFY_PERCENT} % de dégâts de TOUTES
 * provenances</b> — joueur, flèches, canons, autres mobs, et bien sûr le rayon
 * du phare lumineux. La marque dure {@link #MARK_TICKS} ticks et est renouvelée
 * à chaque tick de rayon, donc elle ne tombe que ~6 s après que le phare a
 * lâché la cible.
 *
 * <h2>Amplifier sans boucler</h2>
 * L'amplification est un dégât ADDITIONNEL appliqué après coup via
 * {@link ServerLivingEntityEvents#AFTER_DAMAGE} (même pattern que
 * {@code ZirconWeapons} / {@code Runes} : le coup vanilla garde ses
 * enchantements/crits, on ajoute une fraction du dégât réellement subi). Deux
 * garde-fous empêchent l'emballement :
 * <ul>
 *   <li>{@link #reentrant} : notre propre dégât bonus re-déclenche l'événement,
 *       mais le drapeau le fait sortir immédiatement — pas de récursion
 *       géométrique ;</li>
 *   <li>{@link #withoutAmplification(Runnable)} : le phare d'ombre enveloppe
 *       SON dégât de rayon dedans. Sans ça, le phare marque la cible puis
 *       amplifie son propre tir, et la marque se paierait deux fois sur la
 *       source qui l'a posée — l'ombre affaiblit, elle n'exécute pas.</li>
 * </ul>
 *
 * <p>La marque est purement serveur et volontairement NON persistée : ~6 s de
 * durée de vie, un redémarrage la perd, c'est sans conséquence.
 */
public final class AbyssMark {

    private AbyssMark() {}

    /** durée de la marque (ticks) — 6 s, renouvelée tant que le rayon tient la cible. */
    public static final int MARK_TICKS = 120;
    /** amplification appliquée à tout dégât subi par une cible marquée. */
    public static final float AMPLIFY = 0.50f;
    /** la même, en pourcentage, pour les messages et la javadoc. */
    public static final int AMPLIFY_PERCENT = 50;
    /** période des particules de marque (ticks) : assez dense pour être lisible de loin. */
    private static final int PARTICLE_PERIOD = 4;

    /** état d'une marque : ticks restants + monde où retrouver l'entité. */
    private static final class Mark {
        int ticks;
        final RegistryKey<World> world;
        Mark(int ticks, RegistryKey<World> world) { this.ticks = ticks; this.world = world; }
    }

    /**
     * marques vivantes, par UUID d'entité. Taille attendue : quelques unités
     * (un phare d'ombre = une cible), la boucle de tick est donc négligeable.
     */
    private static final Map<UUID, Mark> MARKED = new HashMap<>();

    /** garde ré-entrant : notre dégât bonus ne se ré-amplifie pas lui-même. */
    private static boolean reentrant = false;

    /** pose ou renouvelle la marque sur une cible. */
    public static void mark(LivingEntity target) {
        if (target == null || !target.isAlive()) return;
        if (!(target.getWorld() instanceof ServerWorld sw)) return;
        Mark m = MARKED.get(target.getUuid());
        if (m != null && m.world.equals(sw.getRegistryKey())) {
            m.ticks = MARK_TICKS;
        } else {
            MARKED.put(target.getUuid(), new Mark(MARK_TICKS, sw.getRegistryKey()));
        }
    }

    /** la cible est-elle actuellement marquée ? (HUD/debug/tooltips) */
    public static boolean isMarked(LivingEntity e) {
        return e != null && MARKED.containsKey(e.getUuid());
    }

    /** ticks restants sur la marque, 0 si aucune. */
    public static int remaining(LivingEntity e) {
        Mark m = e == null ? null : MARKED.get(e.getUuid());
        return m == null ? 0 : m.ticks;
    }

    /**
     * exécute un bloc de code dont les dégâts NE DOIVENT PAS être amplifiés par
     * la marque — c'est ce qui empêche le rayon d'ombre de se booster lui-même.
     */
    public static void withoutAmplification(Runnable body) {
        boolean previous = reentrant;
        reentrant = true;
        try {
            body.run();
        } finally {
            reentrant = previous;
        }
    }

    public static void init() {
        // ── amplification : +50 % du dégât RÉELLEMENT subi, en dégât additionnel ──
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            if (!MARKED.containsKey(entity.getUuid())) return;

            float bonus = taken * AMPLIFY;
            if (bonus <= 0f || !entity.isAlive()) return;

            reentrant = true;
            try {
                // i-frames remises à zéro, sinon le bonus serait purement absorbé.
                // On réutilise la source d'origine : le kill reste crédité à qui
                // a tiré/frappé (joueur, canon, phare lumineux…), la marque n'est
                // qu'un multiplicateur, pas un tueur.
                entity.timeUntilRegen = 0;
                entity.damage(source, bonus);
            } finally {
                reentrant = false;
            }

            world.spawnParticles(ParticleTypes.SCULK_SOUL,
                    entity.getX(), entity.getBodyY(0.7), entity.getZ(),
                    5, 0.25, 0.3, 0.25, 0.01);
        });

        // ── horloge des marques : décompte + halo sombre persistant sur la cible ──
        ServerTickEvents.END_SERVER_TICK.register(srv -> {
            if (MARKED.isEmpty()) return;
            for (Iterator<Map.Entry<UUID, Mark>> it = MARKED.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, Mark> e = it.next();
                Mark m = e.getValue();
                if (--m.ticks <= 0) { it.remove(); continue; }

                ServerWorld w = srv.getWorld(m.world);
                if (w == null) { it.remove(); continue; }
                Entity ent = w.getEntity(e.getKey());
                if (!(ent instanceof LivingEntity le) || !le.isAlive() || le.isRemoved()) {
                    it.remove();
                    continue;
                }
                // visuel de la marque : on voit d'un coup d'œil QUI est vulnérable
                if (m.ticks % PARTICLE_PERIOD == 0) {
                    w.spawnParticles(ParticleTypes.SQUID_INK,
                            le.getX(), le.getBodyY(1.05), le.getZ(),
                            2, 0.28, 0.12, 0.28, 0.0);
                    w.spawnParticles(ParticleTypes.SCULK_SOUL,
                            le.getX(), le.getBodyY(1.15), le.getZ(),
                            1, 0.2, 0.05, 0.2, 0.0);
                }
            }
        });
    }
}
