package gg.echelon.harbor.client;

import gg.echelon.harbor.item.RaftHookItem;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;

/**
 * Animation de viewmodel du HOOK DE RAFT : bref geste de traction vers soi au
 * clic droit (le crochet arme puis tire d'un coup, retour amorti). Purement
 * visuel — la traction réelle des caisses/objets est côté serveur
 * ({@link RaftHookItem#use}). Zéro allocation par frame (que des floats).
 */
public final class HookFeel {

    private static long seenPullNanos = -1;   // dernier usage déjà consommé
    private static long pullNanos = -1;        // départ de l'anim en cours

    private HookFeel() {}

    /** transform appliqué au mesh du hook en 1re personne (après le gunfeel générique). */
    public static void apply(MatrixStack m) {
        long now = System.nanoTime();

        // nouvel usage détecté (posé par RaftHookItem.use côté client)
        long lp = RaftHookItem.lastPullNanos;
        if (lp != seenPullNanos) {
            seenPullNanos = lp;
            pullNanos = now;
        }

        // GESTE DE TRACTION : petit armé vers l'avant (~0,08 s) puis tir sec vers
        // soi et retour élastique amorti (~0,45 s au total).
        if (pullNanos > 0) {
            double t = (now - pullNanos) / 1e9;
            if (t < 0.45) {
                float wind = (float) Math.exp(-t * 40.0);                     // petit armé initial
                float k = (float) (Math.exp(-t * 8.0) * Math.cos(t * 18.0));  // rappel amorti vers soi
                m.translate(0f, 0.02f * k, -0.05f * wind + 0.18f * k);        // z+ = vers le joueur
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-16f * k + 6f * wind));
                m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(5f * k));
            }
        }

        // FLIP du modèle : le crochet était tenu à l'envers. Z 180° (roulis) ne
        // changeait rien de visible ; « même sens » = retourné avant/arrière →
        // flip en YAW (Y 180°). Appliqué en dernier = orientation propre du modèle.
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f));
    }
}
