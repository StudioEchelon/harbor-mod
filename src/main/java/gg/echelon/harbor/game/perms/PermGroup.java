package gg.echelon.harbor.game.perms;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Un GROUPE de permissions (grade) : nom, préfixe chat, poids (priorité), un
 * ensemble de parents (héritage) et une table de nœuds {@code node → grant}
 * (true = accordé, false = nié « -node »). Modèle pur, sans logique réseau.
 */
public final class PermGroup {

    public final String name;              // clé stable (minuscule)
    public String prefix;                  // préfixe chat (peut contenir des codes §)
    public int weight;                     // priorité : le plus lourd gagne
    public boolean isDefault;              // grade attribué aux joueurs sans données
    public final Set<String> parents = new LinkedHashSet<>();
    public final Map<String, Boolean> nodes = new LinkedHashMap<>();

    public PermGroup(String name) {
        this.name = name.toLowerCase();
        this.prefix = "";
        this.weight = 0;
    }

    public PermGroup(String name, String prefix, int weight, boolean isDefault) {
        this.name = name.toLowerCase();
        this.prefix = prefix;
        this.weight = weight;
        this.isDefault = isDefault;
    }

    public PermGroup grant(String node) { nodes.put(node, Boolean.TRUE); return this; }
    public PermGroup deny(String node)  { nodes.put(node, Boolean.FALSE); return this; }
    public PermGroup inherit(String parent) { parents.add(parent.toLowerCase()); return this; }
}
