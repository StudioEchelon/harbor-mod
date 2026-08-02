package gg.echelon.harbor.game;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.VoteCheckPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * BOUTON « J'AI VOTÉ » — le <b>second canal</b>, à la demande.
 *
 * <h2>Pourquoi il existe</h2>
 * Votifier est un canal <b>PUSH</b> : le listing pousse un paquet TCP sur le port
 * 8192 et n'insiste pas. Port fermé, redémarrage pile à cet instant, incident
 * chez la plateforme → <b>le vote est perdu sans trace</b>. Le joueur a voté, ne
 * reçoit rien, et se plaint. Ce bouton ajoute un canal <b>PULL</b> : c'est NOUS
 * qui allons demander à la plateforme « est-ce que ce joueur a voté ? ».
 *
 * <h2>Ce qu'il ne fait surtout pas</h2>
 * <ul>
 *   <li><b>Aucun chemin parallèle de récompense.</b> Un vote confirmé repart dans
 *       {@link Votes#processVote(String, String, String)}, exactement comme un
 *       paquet Votifier : même anti-doublon par couple (joueur, site), même file
 *       hors ligne, même série, même voteparty. Il n'y a qu'un seul endroit au
 *       monde qui verse une récompense de vote.</li>
 *   <li><b>Aucun site sans fenêtre expirée n'est interrogé</b> : si le joueur est
 *       encore dans son délai anti-doublon, la question n'a pas de sens et on
 *       épargne un appel réseau à la plateforme.</li>
 *   <li><b>Aucune URL inventée.</b> Un site dont {@code verifyUrl} (ou le token
 *       qu'elle réclame) est vide n'est jamais appelé : le joueur lit « pas de
 *       vérification pour ce site », ce qui est la vérité, pas une panne.</li>
 * </ul>
 *
 * <h2>Anti-abus — CÔTÉ SERVEUR, jamais côté client</h2>
 * Ce bouton déclenche des appels réseau <b>sortants depuis l'IP du serveur</b>.
 * Un joueur qui le martèle ferait marteler les API des listings par notre
 * serveur : le meilleur moyen de s'y faire bannir. La limite est donc appliquée
 * ici ({@link #COOLDOWN_MS} par joueur), sur le thread serveur, à la réception du
 * paquet. Le client n'est jamais cru sur parole.
 *
 * <h2>Robustesse réseau</h2>
 * Appels sur un <b>fil séparé</b> (pool borné, démon), délai d'attente court
 * ({@link #TIMEOUT}), toute exception attrapée. Le thread serveur n'est touché
 * que pour lire l'état de départ et pour verser la récompense, via
 * {@code server.execute} — exactement le contrat de {@code ShopApi.onServer}.
 * Une plateforme lente ne peut pas figer le serveur.
 */
public final class VoteCheck {

    /** délai minimal entre deux vérifications d'un même joueur. */
    public static final long COOLDOWN_MS = 30_000L;
    /** délai d'attente d'une plateforme : court, une API lente ne bloque personne. */
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    /** garde-fou : jamais plus de sites interrogés que ça en une fois. */
    private static final int MAX_SITES_PER_CHECK = 8;

    private VoteCheck() {}

    /** dernière vérification par joueur — lu/écrit sur le THREAD SERVEUR uniquement. */
    private static final Map<UUID, Long> LAST_CHECK = new HashMap<>();

    /** en cours de vérification : empêche deux passes concurrentes pour un joueur. */
    private static final Map<UUID, Boolean> RUNNING = new HashMap<>();

    private static volatile HttpClient client;
    private static volatile ExecutorService pool;

    public static void init() {
        PayloadTypeRegistry.playC2S().register(VoteCheckPayload.ID, VoteCheckPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(VoteCheckPayload.ID,
                (payload, ctx) -> ctx.server().execute(() -> request(ctx.player())));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(
                s -> shutdown());
    }

    private static synchronized HttpClient http() {
        if (client == null) {
            client = HttpClient.newBuilder()
                    .connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .executor(pool())
                    .build();
        }
        return client;
    }

    private static synchronized ExecutorService pool() {
        if (pool == null) {
            pool = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "harbor-vote-check");
                t.setDaemon(true);   // ne retient JAMAIS l'arrêt du serveur
                return t;
            });
        }
        return pool;
    }

    private static synchronized void shutdown() {
        if (pool != null) { pool.shutdownNow(); pool = null; }
        client = null;
        LAST_CHECK.clear();
        RUNNING.clear();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  DEMANDE DU JOUEUR (thread serveur)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Le joueur a cliqué « J'ai voté ». <b>Thread serveur.</b> Filtre l'abus,
     * choisit les sites à interroger, puis rend la main : tout le réseau part
     * sur le pool.
     */
    public static void request(ServerPlayerEntity pl) {
        if (pl == null || pl.isDisconnected()) return;
        MinecraftServer srv = pl.getServer();
        if (srv == null) return;
        UUID id = pl.getUuid();

        // ── anti-abus : une vérification toutes les 30 s, décidée ICI ──
        long now = System.currentTimeMillis();
        Long last = LAST_CHECK.get(id);
        if (last != null && now - last < COOLDOWN_MS) {
            long left = (COOLDOWN_MS - (now - last) + 999L) / 1000L;
            Notify.info(pl, Text.translatable("harbor.vote.check.wait", left), Notify.GOLD);
            return;
        }
        if (Boolean.TRUE.equals(RUNNING.get(id))) {
            Notify.info(pl, Text.translatable("harbor.vote.check.busy"), Notify.GOLD);
            return;
        }

        // ── quels sites peut-on RÉELLEMENT interroger ? ──
        List<VoteSites.Site> targets = new ArrayList<>();
        int configured = 0;
        for (VoteSites.Site s : VoteSites.all()) {
            if (!s.verifiable()) continue;
            configured++;
            // fenêtre anti-doublon encore ouverte : la réponse ne pourrait rien
            // donner (processVote refuserait), on n'embête pas la plateforme.
            if (Votes.cooldownRemainingMs(id, s.id()) > 0L) continue;
            if (targets.size() < MAX_SITES_PER_CHECK) targets.add(s);
        }

        if (configured == 0) {
            // Aucune plateforme configurée : on le DIT. Pas d'erreur, pas de
            // mensonge — Votifier reste le canal, il fonctionne.
            Notify.info(pl, Text.translatable("harbor.vote.check.none"), Notify.TEAL);
            return;
        }
        LAST_CHECK.put(id, now);
        if (targets.isEmpty()) {
            // tout est configuré mais tout est en cooldown chez nous
            Notify.info(pl, Text.translatable("harbor.vote.check.cooldown"), Notify.TEAL);
            return;
        }

        RUNNING.put(id, Boolean.TRUE);
        String name = pl.getGameProfile().getName();
        Notify.info(pl, Text.translatable("harbor.vote.check.start"), Notify.TEAL);
        Harbor.LOGGER.info("Harbor — Vote : vérification à la demande pour {} sur {} site(s).",
                name, targets.size());

        List<VoteSites.Site> snapshot = List.copyOf(targets);
        try {
            pool().execute(() -> runChecks(srv, id, name, snapshot));
        } catch (Exception e) {                 // pool refusé (arrêt en cours)
            RUNNING.remove(id);
            Harbor.LOGGER.warn("Harbor — Vote : vérification impossible à planifier.", e);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  APPELS RÉSEAU (hors thread serveur)
    // ═══════════════════════════════════════════════════════════════════

    /** résultat d'une plateforme. */
    private enum Outcome { VOTED, NOT_VOTED, UNREACHABLE }

    private static void runChecks(MinecraftServer srv, UUID id, String name,
                                  List<VoteSites.Site> sites) {
        List<String> found = new ArrayList<>();
        int unreachable = 0;
        for (VoteSites.Site s : sites) {
            Outcome o;
            try {
                o = query(s, name);
            } catch (Throwable t) {              // AUCUNE exception ne remonte
                Harbor.LOGGER.warn("Harbor — Vote : vérification {} en échec pour {} : {}",
                        s.id(), name, t.toString());
                o = Outcome.UNREACHABLE;
            }
            if (o == Outcome.VOTED) found.add(s.id());
            else if (o == Outcome.UNREACHABLE) unreachable++;
        }

        final int down = unreachable;
        // retour sur le THREAD SERVEUR : versement + message. Jamais ailleurs.
        srv.execute(() -> {
            RUNNING.remove(id);
            int granted = 0;
            for (String siteId : found) {
                // MÊME point d'entrée que Votifier : anti-doublon compris.
                // Un vote déjà encaissé par Votifier repart en « false » ici.
                if (Votes.processVote(siteId, name, "vote-check")) granted++;
            }
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(id);
            if (pl == null || pl.isDisconnected()) return;

            if (granted > 0) {
                // processVote a déjà envoyé le remerciement détaillé par site :
                // on n'ajoute rien qui ferait doublon à l'écran.
                Harbor.LOGGER.info("Harbor — Vote : vérification pour {} → {} vote(s) versé(s).",
                        name, granted);
            } else if (!found.isEmpty()) {
                // trouvé chez la plateforme mais déjà encaissé chez nous
                Notify.info(pl, Text.translatable("harbor.vote.check.already"), Notify.TEAL);
            } else if (down > 0) {
                Notify.info(pl, Text.translatable("harbor.vote.check.down"), Notify.RED);
            } else {
                Notify.info(pl, Text.translatable("harbor.vote.check.empty"), Notify.TEAL);
            }
            Votes.refresh(pl);
        });
    }

    /** interroge UNE plateforme. Jamais sur le thread serveur. */
    private static Outcome query(VoteSites.Site s, String player) throws Exception {
        URI uri = URI.create(s.verifyEndpoint(player));
        HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Accept", "application/json, text/plain, */*")
                .header("User-Agent", "Harbor-Mod/1.0 (vote-check)");
        HttpRequest req = "POST".equals(s.method())
                ? b.POST(HttpRequest.BodyPublishers.noBody()).build()
                : b.GET().build();

        HttpResponse<String> res = http().send(req, HttpResponse.BodyHandlers.ofString());
        int code = res.statusCode();
        // 404 : plusieurs plateformes s'en servent pour dire « pas de vote »
        // (Top-Serveurs le documente). Ce n'est PAS une panne.
        if (code == 404) return Outcome.NOT_VOTED;
        if (code < 200 || code >= 300) {
            Harbor.LOGGER.warn("Harbor — Vote : {} a répondu HTTP {} à la vérification.", s.id(), code);
            return Outcome.UNREACHABLE;
        }
        String value = extract(s, res.body());
        if (value == null) return Outcome.UNREACHABLE;     // réponse illisible ≠ « pas voté »
        return s.accepts(value) ? Outcome.VOTED : Outcome.NOT_VOTED;
    }

    /**
     * Lit la valeur décisive dans la réponse.
     *
     * <p>{@code verifyRaw} → le corps brut (certaines API renvoient un simple
     * « 0 » / « 1 », sans JSON). Sinon chemin JSON pointé
     * ({@code data.voted}). {@code null} = illisible, et on ne conclut RIEN.</p>
     */
    private static String extract(VoteSites.Site s, String body) {
        if (body == null) return null;
        if (s.verifyRaw() || s.verifyField() == null || s.verifyField().isBlank()) {
            String t = body.trim();
            return t.length() > 64 ? null : t;   // du HTML : ce n'est pas une valeur
        }
        try {
            JsonElement el = JsonParser.parseString(body);
            for (String part : s.verifyField().split("\\.")) {
                if (el == null || !el.isJsonObject()) return null;
                JsonObject o = el.getAsJsonObject();
                if (!o.has(part)) return null;
                el = o.get(part);
            }
            if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) return null;
            return el.getAsString();
        } catch (Exception e) {
            return null;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SUPPORT / TESTS
    // ═══════════════════════════════════════════════════════════════════

    /** oublie la limite de fréquence d'un joueur (commande admin de réinitialisation). */
    public static void clearRateLimit(UUID id) {
        LAST_CHECK.remove(id);
        RUNNING.remove(id);
    }
}
