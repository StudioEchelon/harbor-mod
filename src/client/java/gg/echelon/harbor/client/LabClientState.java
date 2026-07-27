package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Lab;
import gg.echelon.harbor.item.HarpoonItem;
import gg.echelon.harbor.network.LabDataPayload;
import net.minecraft.util.math.MathHelper;

/**
 * CACHE CLIENT de l'ARMEMENT du joueur local — alimenté à chaque
 * {@link LabDataPayload} reçu (connexion, ouverture du labo, chaque achat).
 * Le sélecteur de flèche {@link gg.echelon.harbor.client.fx.WaypointFx} lit
 * ici la portée de grappin EFFECTIVE (améliorée) : jamais d'appel serveur par
 * frame, juste deux doubles mis à jour à la réception.
 */
public final class LabClientState {

    /** portées de récupération effectives, défauts = base des items. */
    private static double handGrab = Lab.HAND_GRAB[0];
    private static double gunGrab = Lab.GUN_GRAB[0];

    private LabClientState() {}

    /** appelé sur le thread client à CHAQUE LabDataPayload (HarborClient). */
    public static void apply(LabDataPayload d) {
        int[] arm = d.arm();
        if (arm == null || arm.length < Lab.ARM_TRACKS) return;
        handGrab = Lab.HAND_GRAB[MathHelper.clamp(arm[Lab.A_REACH], 0, Lab.ARM_MAX)];
        gunGrab = Lab.GUN_GRAB[MathHelper.clamp(arm[Lab.A_PROP], 0, Lab.ARM_MAX)];
    }

    /** monde quitté : retour aux bases (le prochain serveur repoussera l'état). */
    public static void reset() {
        handGrab = Lab.HAND_GRAB[0];
        gunGrab = Lab.GUN_GRAB[0];
    }

    /** portée de grappin effective du harpon tenu (joueur local). */
    public static double effectiveGrab(HarpoonItem h) {
        return h.isGun() ? gunGrab : handGrab;
    }
}
