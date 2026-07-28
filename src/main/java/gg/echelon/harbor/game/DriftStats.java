package gg.echelon.harbor.game;

import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * COMPTEUR DE DÉBRIS — combien de débris flottants le joueur a ramassés
 * DEPUIS SA CONNEXION. Volontairement en mémoire seule : c'est une donnée de
 * confort affichée au scoreboard, elle ne mérite ni fichier de sauvegarde ni
 * paquet dédié (le scoreboard la pousse déjà, cf. {@link ScoreboardHud}).
 *
 * <p>Alimenté par {@code DriftEntity.collect} — main, harpon, mimic vaincu.</p>
 */
public final class DriftStats {

    private static final Map<UUID, Integer> COLLECTED = new ConcurrentHashMap<>();

    private DriftStats() {}

    public static void init() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                COLLECTED.remove(handler.player.getUuid()));
    }

    public static void onCollected(UUID id) {
        if (id != null) COLLECTED.merge(id, 1, Integer::sum);
    }

    public static int collected(UUID id) {
        return id == null ? 0 : COLLECTED.getOrDefault(id, 0);
    }
}
