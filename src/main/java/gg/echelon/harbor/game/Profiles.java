package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ProfileActionPayload;
import gg.echelon.harbor.network.ProfilePayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * PROFIL joueur : une TEINTE d'accent et un SKIN Harbor optionnel.
 *
 * <p>Les deux sont visibles par les autres joueurs, donc l'état est diffusé à
 * tout le monde ({@link ProfilePayload}) : à la connexion on envoie le profil
 * de chacun au nouvel arrivant, et le profil du nouvel arrivant à tous. Un
 * changement rebroadcaste immédiatement.</p>
 *
 * <p>La teinte n'est PAS une couleur de rang : elle sert d'accent personnel
 * (barre de ligne du tablist, carte de profil). Elle ne remplace jamais la
 * couleur de grade, sinon n'importe qui pourrait se peindre en couleur staff.</p>
 *
 * <p>Le catalogue de skins est piloté par la ressource
 * {@code assets/harbor/skins.json} lue côté client. Le serveur ne valide que
 * la longueur : il n'a pas à connaître les assets du pack.</p>
 */
public final class Profiles {

    /** teintes proposées — mêmes encres que le reste de la DA. */
    public static final int[] TINTS = {
            0x5AE68C, 0x6FD3E8, 0xF2B33D, 0xFF7B84, 0xC292FF, 0xFFA14D,
            0x86E89B, 0xBFE6FF, 0xFF9CD6, 0xFFEEA8, 0xCED6E0, 0x8FA6B2,
    };

    /** 0 = AUCUNE teinte : le skin garde ses couleurs d'origine. C'est la
     *  valeur par défaut — teinter le skin de tout le monde d'office serait
     *  imposer une couleur à des joueurs qui n'ont rien demandé. */
    public static final int DEFAULT_TINT = 0;

    /**
     * Hôtes autorisés pour un skin {@code u:<url>}. Le choix est diffusé à
     * TOUS les clients, qui téléchargent l'URL automatiquement : sans liste
     * blanche, n'importe quel joueur ferait appeler l'adresse de son choix par
     * tout le serveur (collecte d'IP, charge arbitraire).
     */
    private static final java.util.Set<String> SKIN_HOSTS = java.util.Set.of(
            "textures.minecraft.net", "minecraft.novaskin.me", "novaskin.me",
            "mineskin.org", "api.mineskin.org", "s.namemc.com",
            "crafatar.com", "minotar.net");

    private record Profile(int tint, String skin) {}

    private static final Map<UUID, Profile> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static boolean dirty;

    private Profiles() {}

    // ── lecture (utilisée par le chat / le tablist) ───────────────────────

    public static int tint(UUID id) {
        Profile p = DATA.get(id);
        return p == null ? DEFAULT_TINT : p.tint();
    }

    public static String skin(UUID id) {
        Profile p = DATA.get(id);
        return p == null || p.skin() == null ? "" : p.skin();
    }

    // ── cycle de vie ──────────────────────────────────────────────────────

    public static void init() {
        PayloadTypeRegistry.playS2C().register(ProfilePayload.ID, ProfilePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ProfileActionPayload.ID, ProfileActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ProfileActionPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handle(ctx.player(), payload)));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // à la connexion : le nouveau reçoit tout le monde, tout le monde le reçoit
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
            ServerPlayerEntity pl = handler.player;
            for (ServerPlayerEntity other : s.getPlayerManager().getPlayerList()) {
                ServerPlayNetworking.send(pl, snapshot(other.getUuid(), false));
            }
            broadcast(pl.getUuid(), false);
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("profil").executes(ctx -> open(ctx.getSource().getPlayer())));
            dispatcher.register(literal("profile").executes(ctx -> open(ctx.getSource().getPlayer())));
        });
    }

    private static int open(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        ServerPlayNetworking.send(pl, snapshot(pl.getUuid(), true));
        return 1;
    }

    private static ProfilePayload snapshot(UUID id, boolean open) {
        return new ProfilePayload(id, tint(id), skin(id), open);
    }

    private static void broadcast(UUID id, boolean open) {
        if (server == null) return;
        ProfilePayload p = snapshot(id, open);
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(pl, p);
        }
    }

    private static void handle(ServerPlayerEntity pl, ProfileActionPayload a) {
        Profile cur = DATA.getOrDefault(pl.getUuid(), new Profile(DEFAULT_TINT, ""));
        Profile next;
        if (a.op() == ProfileActionPayload.OP_TINT) {
            // seule une teinte du catalogue est acceptée : sinon un client
            // modifié se peindrait n'importe quelle couleur, y compris celles
            // réservées aux grades.
            int t = a.tint();
            boolean ok = t == 0;                  // 0 = retirer la teinte
            for (int c : TINTS) if (c == t) { ok = true; break; }
            if (!ok) return;
            next = new Profile(t, cur.skin());
        } else if (a.op() == ProfileActionPayload.OP_SKIN) {
            String s = a.skin() == null ? "" : a.skin().trim();
            if (!validSkin(s)) return;
            next = new Profile(cur.tint(), s);
        } else {
            return;
        }
        Harbor.LOGGER.info("[profil] {} → teinte={} skin='{}'",
                pl.getGameProfile().getName(), Integer.toHexString(next.tint()), next.skin());
        DATA.put(pl.getUuid(), next);
        dirty = true;
        broadcast(pl.getUuid(), false);
    }

    /**
     * Une spec de skin valide : vide (aucun), {@code p:<pseudo>} ou
     * {@code u:<url https d'un hôte autorisé>}.
     */
    public static boolean validSkin(String s) {
        if (s.isEmpty()) return true;
        if (s.length() > 240) return false;
        if (s.startsWith("p:")) return s.substring(2).matches("[A-Za-z0-9_]{1,16}");
        if (s.startsWith("u:")) {
            try {
                java.net.URI u = java.net.URI.create(s.substring(2));
                if (!"https".equalsIgnoreCase(u.getScheme())) return false;
                String h = u.getHost();
                return h != null && SKIN_HOSTS.contains(h.toLowerCase(java.util.Locale.ROOT));
            } catch (Exception ex) {
                return false;
            }
        }
        return false;
    }

    // ── persistance ───────────────────────────────────────────────────────

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_profiles.json");
    }

    public static void save() {
        if (server == null || !dirty) return;
        JsonObject root = new JsonObject();
        for (var e : DATA.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("tint", e.getValue().tint());
            o.addProperty("skin", e.getValue().skin());
            root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
            dirty = false;
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde profils impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) {
                // une entrée corrompue ne doit pas faire tomber tout le fichier
                try {
                    JsonObject o = root.getAsJsonObject(k);
                    DATA.put(UUID.fromString(k), new Profile(
                            o.has("tint") ? o.get("tint").getAsInt() : DEFAULT_TINT,
                            o.has("skin") ? o.get("skin").getAsString() : ""));
                } catch (Exception ignored) { }
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement profils impossible", ex);
        }
    }
}
