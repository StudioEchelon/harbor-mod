package gg.echelon.harbor.client;

import gg.echelon.harbor.game.Cosmetics;
import gg.echelon.harbor.network.CosmeticEquipPayload;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Miroir CLIENT des cosmétiques équipés de chaque joueur (poussé par
 * {@link CosmeticEquipPayload}). Lu par le rendu : {@code HatFeature} pour les
 * chapeaux et {@code CapeCosmeticFeature} pour les capes. Gabarit : la map UUID
 * des emotes.
 */
public final class ClientCosmetics {

    /** UUID joueur → ids équipés par slot (indexé sur Cosmetics.Slot.ordinal). */
    private static final Map<UUID, String[]> EQUIPPED = new HashMap<>();

    private ClientCosmetics() {}

    /**
     * FUITE (corrigée) : {@code EQUIPPED} n'était purgé nulle part — il grossissait
     * d'une entrée par joueur croisé, sur TOUTES les sessions du client (changer
     * de serveur ne le vidait pas). À appeler à la déconnexion client.
     */
    public static void reset() { EQUIPPED.clear(); }

    public static void update(CosmeticEquipPayload p) {
        EQUIPPED.put(p.player(), p.equipped());
    }

    /** id équipé d'un joueur pour un slot donné, ou null. */
    public static String slot(UUID player, Cosmetics.Slot slot) {
        if (player == null) return null;
        String[] eq = EQUIPPED.get(player);
        if (eq == null || slot.ordinal() >= eq.length) return null;
        return eq[slot.ordinal()];
    }

    /** cosmétique équipé (résolu depuis le catalogue) ou null. */
    public static Cosmetics.Cosmetic equipped(UUID player, Cosmetics.Slot slot) {
        return Cosmetics.byId(slot(player, slot));
    }

}
