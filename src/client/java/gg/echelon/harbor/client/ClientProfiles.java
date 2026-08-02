package gg.echelon.harbor.client;

import gg.echelon.harbor.network.ProfilePayload;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Cache client des profils (teinte + skin) de TOUS les joueurs vus.
 *
 * <p>Le skin est une « spec » textuelle : {@code ""} (aucun), {@code p:<pseudo>}
 * pour le skin d'un compte premium, {@code u:<url>} pour un PNG externe. Sa
 * résolution en texture est déléguée à {@link HarborSkins}, qui télécharge et
 * teinte hors du fil de rendu.</p>
 */
public final class ClientProfiles {

    private static final Map<UUID, Integer> TINTS = new HashMap<>();
    private static final Map<UUID, String> SKINS = new HashMap<>();

    private ClientProfiles() {}

    public static void set(ProfilePayload p) {
        TINTS.put(p.player(), p.tint());
        SKINS.put(p.player(), p.skin());
        gg.echelon.harbor.Harbor.LOGGER.info("[profil] reçu {} teinte={} skin='{}'",
                p.player(), Integer.toHexString(p.tint()), p.skin());
    }

    /** 0 = aucune teinte choisie (le skin garde ses couleurs d'origine). */
    public static int tint(UUID id) {
        Integer t = TINTS.get(id);
        return t == null ? 0 : t;
    }

    public static String skin(UUID id) {
        String s = SKINS.get(id);
        return s == null ? "" : s;
    }

    public static int selfTint() {
        var mc = MinecraftClient.getInstance();
        return mc.player == null ? 0 : tint(mc.player.getUuid());
    }

    public static String selfSkin() {
        var mc = MinecraftClient.getInstance();
        return mc.player == null ? "" : skin(mc.player.getUuid());
    }

    /**
     * Texture à utiliser pour ce joueur, ou {@code null} pour garder son skin
     * Mojang. Rend {@code null} tant que le téléchargement n'a pas abouti.
     */
    public static Identifier skinTexture(UUID id) {
        String spec = skin(id);
        int tint = tint(id);
        // teinte seule, sans skin choisi : on teinte quand même le skin du
        // compte, sinon « la teinte sur le skin » ne marcherait qu'avec un
        // skin importé.
        if (spec.isEmpty()) {
            if (tint == 0) return null;
            var mc = MinecraftClient.getInstance();
            var entry = mc.getNetworkHandler() == null ? null : mc.getNetworkHandler().getPlayerListEntry(id);
            String name = entry == null ? null : entry.getProfile().getName();
            if (name == null) return null;
            spec = "p:" + name;
        }
        return HarborSkins.resolve(spec, tint);
    }
}
