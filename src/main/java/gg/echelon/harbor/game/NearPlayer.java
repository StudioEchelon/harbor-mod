package gg.echelon.harbor.game;

import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

/**
 * PROXIMITÉ HORIZONTALE d'un joueur.
 *
 * <p>Tous les systèmes de worldgen d'Harbor (îles, épaves, structures, décor de
 * fond, minerais) ne travaillent qu'à proximité d'un joueur. Ils appelaient
 * {@code world.getClosestPlayer(x, 0, z, range, false)} — or cette méthode
 * mesure une distance <b>3D</b>. Dans {@code harbor:ocean} le niveau de la mer
 * est à <b>384</b> : la composante Y valait donc à elle seule ~385, toujours
 * supérieure aux portées utilisées (160-256), si bien qu'aucun joueur n'était
 * jamais trouvé et que <b>rien ne se générait</b>.
 *
 * <p>On ne compare donc que X/Z, ce qui est de toute façon la sémantique
 * voulue : « un joueur est-il dans les parages de cette colonne ? ».
 */
public final class NearPlayer {

    private NearPlayer() {}

    /** vrai si un joueur du monde est à moins de {@code range} blocs en X/Z. */
    public static boolean within(ServerWorld world, double x, double z, double range) {
        double r2 = range * range;
        for (ServerPlayerEntity p : world.getPlayers()) {
            if (p.isSpectator()) continue;
            double dx = p.getX() - x, dz = p.getZ() - z;
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }
}
