package gg.echelon.harbor.game.perms;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Données de permission d'un JOUEUR : un ou plusieurs groupes, des nœuds
 * individuels, et des assignations TEMPORAIRES (groupe ou nœud) dont on stocke
 * l'instant d'expiration ABSOLU (epoch ms) — le temps tourne même serveur
 * éteint, base des futurs abonnements payants.
 */
public final class PermUser {

    public final UUID id;
    public String name;                                       // dernier pseudo connu
    public final Set<String> groups = new LinkedHashSet<>();  // groupes permanents
    public final Map<String, Boolean> nodes = new LinkedHashMap<>();
    public final Map<String, Long> tempGroups = new LinkedHashMap<>();   // groupe → expiry ms
    public final Map<String, Long> tempNodes = new LinkedHashMap<>();    // nœud → expiry ms

    public PermUser(UUID id, String name) {
        this.id = id;
        this.name = name == null ? "?" : name;
    }

    /** purge les temporaires arrivés à échéance ; renvoie true si quelque chose a expiré. */
    public boolean pruneExpired(long now) {
        boolean changed = tempGroups.values().removeIf(exp -> exp <= now);
        changed |= tempNodes.values().removeIf(exp -> exp <= now);
        return changed;
    }

    public boolean isEmpty() {
        return groups.isEmpty() && nodes.isEmpty() && tempGroups.isEmpty() && tempNodes.isEmpty();
    }
}
