package gg.echelon.harbor.client;

import net.minecraft.util.math.MathHelper;

/**
 * ÉTAT CLIENT DU FEEL DE MÊLÉE — calqué sur {@link GunFeel}.
 *
 * <p>Purement visuel : les dégâts/knockback restent serveur ({@code MeleeCombat}).
 * Alimenté par le payload {@code MeleeHitPayload} reçu à chaque coup.</p>
 *
 * <ul>
 *   <li><b>Hitstop</b> : bref « gel » d'impact (~70 ms, 110 ms si arme lourde).
 *       On ne peut pas geler le tick serveur côté client ; on simule la sensation
 *       par un pic de shake très court + un micro-punch de vue (lu par les mixins
 *       de rendu). C'est le ressenti « ça cogne » sans désync.</li>
 *   <li><b>Shake</b> caméra : bruit yaw+pitch amorti (~150 ms), renforcé au crit
 *       et sur arme lourde — lu par {@code MeleeCameraMixin}.</li>
 *   <li><b>Combo</b> : dernier palier reçu + son horodatage, pour le HUD.</li>
 * </ul>
 */
public final class MeleeFeel {

    private MeleeFeel() {}

    private static long hitNanos = -1;         // début du dernier impact
    private static long hitstopUntil = -1;     // fin du hitstop
    private static float shakeAmp = 0f;        // amplitude de shake au moment du coup
    private static long seed = 1;              // graine de bruit (varie par coup)

    /** dernier palier de combo reçu + instant (ms) — pour le HUD. */
    public static int combo = 0;
    public static long comboAtMs = 0;

    private static final double SHAKE_LIFE = 0.15;    // s

    /** Appelé à la réception d'un coup (thread client). */
    public static void onHit(boolean crit, boolean heavy, int comboLevel) {
        long now = System.nanoTime();
        hitNanos = now;
        long stopMs = heavy ? 110 : 70;
        hitstopUntil = now + stopMs * 1_000_000L;
        shakeAmp = (heavy ? 2.4f : 1.3f) * (crit ? 1.5f : 1f);
        seed = now;
        combo = comboLevel;
        comboAtMs = System.currentTimeMillis();
    }

    /** Hitstop actif ? (fenêtre d'impact très courte) */
    public static boolean hitstopActive() {
        return hitstopUntil > 0 && System.nanoTime() < hitstopUntil;
    }

    /** Micro-punch de recul (°) au tout début de l'impact — pattern GunFeel.cameraKick. */
    public static float cameraPunch() {
        if (hitNanos < 0) return 0f;
        double t = (System.nanoTime() - hitNanos) / 1e9;
        if (t > 0.12) return 0f;
        // montée sèche 20 ms puis récupération 100 ms
        float p = t < 0.02 ? (float) (t / 0.02) : 1f - (float) ((t - 0.02) / 0.10);
        return shakeAmp * 0.6f * MathHelper.clamp(p, 0f, 1f);
    }

    /** Décalage de shake sur un axe (°) : bruit pseudo-aléatoire amorti. */
    private static float shake(long salt) {
        if (hitNanos < 0) return 0f;
        double t = (System.nanoTime() - hitNanos) / 1e9;
        if (t > SHAKE_LIFE) return 0f;
        float decay = (float) (1.0 - t / SHAKE_LIFE);
        // bruit haute fréquence signé, déterministe par coup
        float n = (float) Math.sin((seed ^ salt) * 0.001 + t * 90.0);
        return shakeAmp * decay * decay * n * 0.5f;
    }

    public static float shakeYaw()   { return shake(0x9E3779B9L); }
    public static float shakePitch() { return shake(0x7F4A7C15L); }
}
