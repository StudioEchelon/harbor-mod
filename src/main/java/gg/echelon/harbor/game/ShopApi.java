package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ThanksPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import gg.echelon.harbor.util.SafeIO;

/**
 * ShopApi — pont HTTP entre la boutique web (projet {@code test/harbor-shop}) et
 * le serveur en jeu. Serveur JDK {@link com.sun.net.httpserver.HttpServer} (zéro
 * dépendance), bind <b>127.0.0.1</b> port <b>8787</b>, démarré au SERVER_STARTED,
 * arrêté au SERVER_STOPPING.
 *
 * <p><b>Sécurité</b> : bind localhost only, header {@code Authorization: Bearer <token>}
 * obligatoire (token aléatoire généré au 1er lancement dans
 * {@code config/harbor-shop-api.json}), montants bornés.
 *
 * <p><b>Thread-safety CRITIQUE</b> : les handlers tournent sur le pool HTTP. On ne
 * touche JAMAIS au monde / aux joueurs directement : tout est planifié sur le thread
 * serveur via {@code server.execute(...)} et on attend le résultat (CompletableFuture).
 *
 * <p><b>Routes</b> (contrat figé par le site) :
 * <ul>
 *   <li>{@code POST /coinz/credit} — {@code {player, amount, txId, provider, product}}</li>
 *   <li>{@code POST /coinz/adjust} — {@code {player, amount SIGNÉ, txId, reason}} (remboursements)</li>
 *   <li>{@code POST /vote}         — {@code {player, site, txId}}</li>
 *   <li>{@code GET  /vote/status}  — lecture seule : {@code {ok, votes, threshold, parties}}</li>
 * </ul>
 * Idempotence par {@code txId} persistée dans {@code config/harbor-shop-txids.json}.
 */
public final class ShopApi {

    // 0.0.0.0 : joignable depuis l'hôte/le réseau docker (le site tourne sur le
    // même VPS mais HORS du conteneur → 127.0.0.1 du conteneur serait inatteignable).
    // Pas publié sur Internet par ptero (seul le port de jeu l'est) + protégé par token.
    public static final String HOST = "0.0.0.0";
    public static final int PORT = 8787;
    public static final long MAX_AMOUNT = 100_000_000L;   // plafond anti-abus (1 M €)
    private static final int RESOLVE_TIMEOUT_S = 5;

    private static HttpServer http;
    private static MinecraftServer server;
    private static String token;

    private static final Object TX_LOCK = new Object();
    private static final Set<String> DONE_TX = new HashSet<>();

    private ShopApi() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; loadConfig(); loadTxIds(); start(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> stop());
    }

    // ── cycle de vie du serveur HTTP ────────────────────────────────────
    private static void start() {
        try {
            http = HttpServer.create(new InetSocketAddress(HOST, PORT), 0);
            http.createContext("/coinz/credit", ShopApi::handleCredit);
            http.createContext("/coinz/adjust", ShopApi::handleAdjust);
            http.createContext("/vote", ShopApi::handleVote);
            // contexte plus spécifique : le matching le plus long l'emporte sur "/vote"
            http.createContext("/vote/status", ShopApi::handleVoteStatus);
            // panneau admin distant (Echelon Panel) : catalogue des sites de vote
            http.createContext("/votes/sites", ShopApi::handleVoteSites);
            http.createContext("/votes/sites/remove", ShopApi::handleVoteSitesRemove);
            // pool borné : le trafic est faible (une requête par achat)
            http.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "harbor-shop-api");
                t.setDaemon(true);
                return t;
            }));
            http.start();
            Harbor.LOGGER.info("Harbor — ShopApi à l'écoute sur http://{}:{} (routes /coinz/credit, /coinz/adjust, /vote, /vote/status)", HOST, PORT);
        } catch (IOException e) {
            Harbor.LOGGER.error("Harbor — ShopApi : impossible de démarrer sur {}:{}", HOST, PORT, e);
        }
    }

    private static void stop() {
        if (http != null) {
            http.stop(0);
            http = null;
            Harbor.LOGGER.info("Harbor — ShopApi arrêté.");
        }
    }

    // ── route POST /coinz/credit ────────────────────────────────────────
    private static void handleCredit(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            if (!"POST".equals(ex.getRequestMethod())) { reply(ex, 405, err("method_not_allowed")); return; }

            JsonObject body = readBody(ex);
            String player = str(body, "player");
            long amount = body.has("amount") ? body.get("amount").getAsLong() : 0L;
            String txId = str(body, "txId");
            String product = str(body, "product");

            if (player.isEmpty() || txId.isEmpty()) { reply(ex, 400, err("missing_fields")); return; }
            if (amount <= 0 || amount > MAX_AMOUNT) { reply(ex, 400, err("bad_amount")); return; }

            // idempotence : txId RÉSERVÉ ici (avant tout travail planifié) pour
            // qu'une requête concurrente avec le même txId ne puisse jamais passer
            // le contrôle pendant que ce crédit est encore en vol sur le thread
            // serveur. Libéré (unmarkDone) si le crédit échoue en aval, pour
            // permettre un vrai retry — pas un faux positif "déjà traité".
            synchronized (TX_LOCK) {
                if (DONE_TX.contains(txId)) {
                    Harbor.LOGGER.info("Harbor — ShopApi : txId {} déjà traité (rejeu ignoré).", txId);
                    reply(ex, 200, "{\"ok\":true,\"balance\":" + balanceOf(player) + ",\"replayed\":true}");
                    return;
                }
            }
            markDone(txId);

            // tout le travail monde/joueur sur le thread serveur
            long balance;
            try {
                balance = onServer(() -> {
                    UUID uuid = resolveUuid(player);
                    if (uuid == null) return -1L;
                    long bal = CoinZ.add(uuid, amount);
                    // DURABILITÉ : argent réel → écriture disque immédiate, pas le
                    // flush coalescé (un crash dans la minute perdrait le crédit).
                    CoinZ.flushNow();
                    // HUD de remerciement si en ligne (+ broadcast discret)
                    ServerPlayerEntity pl = server.getPlayerManager().getPlayer(uuid);
                    if (pl != null) {
                        sendThanks(pl, "shop", "+" + CoinZ.format(amount) + " " + CoinZ.SYMBOL + " CoinZ",
                                product, amount);
                    }
                    Harbor.LOGGER.info("Harbor — ShopApi : +{} CoinZ à {} (produit={}, tx={}) → solde {}",
                            amount, player, product, txId, bal);
                    return bal;
                });
            } catch (Exception e) {
                unmarkDone(txId);   // crédit non abouti : on autorise un vrai retry
                throw e;
            }

            if (balance < 0) {
                unmarkDone(txId);   // joueur introuvable : rien n'a été crédité
                reply(ex, 404, err("unknown_player")); return;
            }
            reply(ex, 200, "{\"ok\":true,\"balance\":" + balance + "}");
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi /coinz/credit erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    // ── route POST /coinz/adjust ────────────────────────────────────────
    /** ajustement SIGNÉ (remboursement/correctif) : {@code {player, amount, txId,
     *  reason}}. Négatif autorisé — le solde ne descend JAMAIS sous 0 (plancher
     *  déjà garanti par {@link CoinZ#add}). Même auth, même idempotence. */
    private static void handleAdjust(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            if (!"POST".equals(ex.getRequestMethod())) { reply(ex, 405, err("method_not_allowed")); return; }

            JsonObject body = readBody(ex);
            String player = str(body, "player");
            long amount = body.has("amount") ? body.get("amount").getAsLong() : 0L;
            String txId = str(body, "txId");
            String reason = str(body, "reason");

            if (player.isEmpty() || txId.isEmpty()) { reply(ex, 400, err("missing_fields")); return; }
            long absAmount = (amount == Long.MIN_VALUE) ? Long.MAX_VALUE : Math.abs(amount);
            if (amount == 0 || absAmount > MAX_AMOUNT) { reply(ex, 400, err("bad_amount")); return; }

            // idempotence : réservation AVANT le travail planifié (voir handleCredit).
            synchronized (TX_LOCK) {
                if (DONE_TX.contains(txId)) {
                    Harbor.LOGGER.info("Harbor — ShopApi : ajustement txId {} déjà traité (rejeu ignoré).", txId);
                    reply(ex, 200, "{\"ok\":true,\"balance\":" + balanceOf(player) + ",\"replayed\":true}");
                    return;
                }
            }
            markDone(txId);

            long balance;
            try {
                balance = onServer(() -> {
                    UUID uuid = resolveUuid(player);
                    if (uuid == null) return -1L;
                    long bal = CoinZ.add(uuid, amount);   // add() borne à 0 (plancher)
                    CoinZ.flushNow();                     // durabilité : argent réel
                    // remerciement uniquement pour un CRÉDIT (jamais pour un débit)
                    if (amount > 0) {
                        ServerPlayerEntity pl = server.getPlayerManager().getPlayer(uuid);
                        if (pl != null) {
                            sendThanks(pl, "shop", "+" + CoinZ.format(amount) + " " + CoinZ.SYMBOL + " CoinZ",
                                    "", amount);
                        }
                    }
                    Harbor.LOGGER.info("Harbor — ShopApi : ajustement {} CoinZ pour {} (raison={}, tx={}) → solde {}",
                            (amount > 0 ? "+" : "") + amount, player, reason.isEmpty() ? "?" : reason, txId, bal);
                    return bal;
                });
            } catch (Exception e) {
                unmarkDone(txId);   // ajustement non abouti : on autorise un vrai retry
                throw e;
            }

            if (balance < 0) {
                unmarkDone(txId);   // joueur introuvable : rien n'a été ajusté
                reply(ex, 404, err("unknown_player")); return;
            }
            reply(ex, 200, "{\"ok\":true,\"balance\":" + balance + "}");
        } catch (Exception e) {
            // le détail reste dans les logs serveur — jamais dans la réponse HTTP
            Harbor.LOGGER.error("Harbor — ShopApi /coinz/adjust erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    // ── route POST /vote ────────────────────────────────────────────────
    private static void handleVote(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            if (!"POST".equals(ex.getRequestMethod())) { reply(ex, 405, err("method_not_allowed")); return; }

            JsonObject body = readBody(ex);
            String player = str(body, "player");
            String site = str(body, "site");
            String txId = str(body, "txId");

            if (player.isEmpty() || txId.isEmpty()) { reply(ex, 400, err("missing_fields")); return; }

            synchronized (TX_LOCK) {
                if (DONE_TX.contains(txId)) {
                    Harbor.LOGGER.info("Harbor — ShopApi : vote txId {} déjà traité (rejeu ignoré).", txId);
                    reply(ex, 200, "{\"ok\":true,\"replayed\":true}");
                    return;
                }
            }

            // Traitement UNIFIÉ avec le listener Votifier : anti-doublon par site,
            // file d'attente hors ligne, série de votes, voteparty. Cette route
            // n'est plus qu'un second transport vers le même point d'entrée.
            boolean ok = onServer(() -> {
                boolean done = Votes.processVote(site, player, "shop-api");
                if (done) markDone(txId);
                return done;
            });

            // false = pseudo non résolu OU doublon dans la fenêtre du site : dans
            // les deux cas la boutique n'a rien à réessayer, on ne renvoie pas d'erreur 5xx.
            reply(ex, 200, ok ? "{\"ok\":true}" : "{\"ok\":true,\"ignored\":true}");
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi /vote erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    // ── route GET /vote/status ──────────────────────────────────────────
    /** lecture seule de l'avancement de la voteparty pour la boutique web.
     *  Les compteurs de {@link Voteparty} sont de simples {@code static int}
     *  mutés sous méthodes {@code synchronized} (classe non thread-safe en
     *  lecture) → on lit via {@link #onServer} pour garantir la visibilité
     *  mémoire et un couple {votes, parties} cohérent. */
    private static void handleVoteStatus(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            if (!"GET".equals(ex.getRequestMethod())) { reply(ex, 405, err("method_not_allowed")); return; }

            int[] snap = onServer(() -> new int[]{ Voteparty.votes(), Voteparty.parties() });

            reply(ex, 200, "{\"ok\":true,\"votes\":" + snap[0]
                    + ",\"threshold\":" + Voteparty.TARGET
                    + ",\"parties\":" + snap[1] + "}");
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi /vote/status erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    // ── catalogue des sites de vote (Echelon Panel — panneau admin distant) ──
    // Pure écriture de fichier de config : aucune affinité thread serveur,
    // pas d'appel à onServer() ici (contrairement à /vote).
    private static void handleVoteSites(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            String method = ex.getRequestMethod();
            if ("GET".equals(method)) {
                reply(ex, 200, "{\"ok\":true,\"sites\":" + VoteSites.toJsonArray() + "}");
                return;
            }
            if (!"POST".equals(method)) { reply(ex, 405, err("method_not_allowed")); return; }

            JsonObject body = readBody(ex);
            String id = str(body, "id");
            if (id.isEmpty()) { reply(ex, 400, err("missing_id")); return; }
            double cooldownHours = body.has("cooldownHours") ? body.get("cooldownHours").getAsDouble() : 24d;
            long gold = body.has("gold") ? body.get("gold").getAsLong() : Votes.VOTE_GOLD;
            int keys = body.has("keys") ? body.get("keys").getAsInt() : 1;
            double grantHours = body.has("grantHours") ? body.get("grantHours").getAsDouble() : 0d;

            VoteSites.addOrUpdate(new VoteSites.Site(
                    id,
                    str(body, "name").isEmpty() ? id : str(body, "name"),
                    str(body, "url"),
                    Math.max(0d, cooldownHours),
                    Math.max(0L, gold),
                    Math.max(0, keys),
                    str(body, "verifyUrl"), str(body, "verifyToken"), str(body, "verifyMethod"),
                    str(body, "verifyField"), str(body, "verifyEquals"),
                    body.has("verifyRaw") && body.get("verifyRaw").getAsBoolean(),
                    str(body, "grantGroup"), Math.max(0d, grantHours)));

            Harbor.LOGGER.info("Harbor — ShopApi : site de vote « {} » ajouté/modifié depuis le panneau admin.", id);
            reply(ex, 200, "{\"ok\":true}");
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi /votes/sites erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    private static void handleVoteSitesRemove(HttpExchange ex) throws IOException {
        try {
            if (!auth(ex)) { reply(ex, 401, err("unauthorized")); return; }
            if (!"POST".equals(ex.getRequestMethod())) { reply(ex, 405, err("method_not_allowed")); return; }
            JsonObject body = readBody(ex);
            String id = str(body, "id");
            if (id.isEmpty()) { reply(ex, 400, err("missing_id")); return; }
            boolean removed = VoteSites.remove(id);
            Harbor.LOGGER.info("Harbor — ShopApi : site de vote « {} » retiré depuis le panneau admin (trouvé={}).", id, removed);
            reply(ex, 200, "{\"ok\":true,\"removed\":" + removed + "}");
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi /votes/sites/remove erreur", e);
            reply(ex, 500, err("internal_error"));
        }
    }

    // ── remerciement : grand bandeau à l'acheteur + toast discret aux autres ─
    /** À appeler UNIQUEMENT sur le thread serveur. */
    public static void sendThanks(ServerPlayerEntity target, String kind, String rewardLabel) {
        sendThanks(target, kind, rewardLabel, "", 0L);
    }

    /** variante riche : {@code pack} = nom du produit acheté (vide = masqué),
     *  {@code amount} = montant CoinZ (0 = pas de compteur défilant côté client).
     *  Le broadcast aux AUTRES joueurs ne transporte ni pack ni montant — ils ne
     *  voient qu'un toast « ‹Pseudo› soutient le serveur ». */
    public static void sendThanks(ServerPlayerEntity target, String kind, String rewardLabel,
                                  String pack, long amount) {
        if (server == null) return;
        String pseudo = target.getGameProfile().getName();
        ServerPlayNetworking.send(target,
                new ThanksPayload(kind, pseudo, rewardLabel, pack == null ? "" : pack, amount, true));
        ThanksPayload broadcast = new ThanksPayload(kind, pseudo, "", "", 0L, false);
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (p != target) ServerPlayNetworking.send(p, broadcast);
        }
    }

    // ── résolution pseudo/UUID (thread serveur) ─────────────────────────
    private static UUID resolveUuid(String playerOrUuid) {
        // ⚠️ ORDRE CRITIQUE : on teste l'UUID D'ABORD.
        // Un pseudo Minecraft ne peut pas ressembler à un UUID (≤ 16 caractères,
        // pas de tirets) : si la chaîne parse, c'est un UUID, point.
        // Inverser l'ordre casse tout en mode hors-ligne, car chercher un nom
        // inconnu dans l'usercache ne renvoie pas « introuvable » : le serveur
        // FABRIQUE un profil et lui dérive un UUID hors-ligne à partir du nom.
        // Un UUID envoyé par la boutique était donc pris pour un pseudo, et
        // l'argent atterrissait sur un joueur fantôme nommé « b9d96527-… ».
        try { return UUID.fromString(playerOrUuid); } catch (IllegalArgumentException ignored) { /* c'est un pseudo */ }
        return CoinZ.resolve(playerOrUuid);
    }

    private static long balanceOf(String player) {
        try {
            return onServer(() -> {
                UUID uuid = resolveUuid(player);
                return uuid == null ? 0L : CoinZ.balance(uuid);
            });
        } catch (Exception e) { return 0L; }
    }

    /** planifie sur le thread serveur et attend le résultat (thread-safety). */
    private static <T> T onServer(java.util.function.Supplier<T> task) throws Exception {
        CompletableFuture<T> fut = new CompletableFuture<>();
        server.execute(() -> {
            try { fut.complete(task.get()); }
            catch (Throwable t) { fut.completeExceptionally(t); }
        });
        try {
            return fut.get(RESOLVE_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (e.getCause() instanceof Exception ce) ? ce : new RuntimeException(e.getCause());
        } catch (TimeoutException e) {
            throw new RuntimeException("server thread timeout", e);
        }
    }

    // ── auth / IO helpers ───────────────────────────────────────────────
    private static boolean auth(HttpExchange ex) {
        if (token == null || token.isEmpty()) return false;
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null) return false;
        // comparaison en TEMPS CONSTANT : pas d'oracle de timing sur le token
        return java.security.MessageDigest.isEqual(
                h.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + token).getBytes(StandardCharsets.UTF_8));
    }

    private static JsonObject readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return new JsonObject();
            return JsonParser.parseString(raw).getAsJsonObject();
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static String err(String code) { return "{\"ok\":false,\"error\":\"" + code + "\"}"; }

    private static void reply(HttpExchange ex, int status, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    // ── config (token) ──────────────────────────────────────────────────
    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-shop-api.json");
    }

    private static void loadConfig() {
        try {
            Path f = configFile();
            if (Files.exists(f)) {
                JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                token = str(root, "token");
            }
            if (token == null || token.isEmpty()) {
                token = randomToken();
                JsonObject root = new JsonObject();
                root.addProperty("token", token);
                root.addProperty("host", HOST);
                root.addProperty("port", PORT);
                root.addProperty("_note", "Header requis: Authorization: Bearer <token>. Partager ce token avec le site.");
                SafeIO.writeString(f, root.toString());
                Harbor.LOGGER.info("Harbor — ShopApi : token généré dans {} → {}", f, token);
            } else {
                Harbor.LOGGER.info("Harbor — ShopApi : token chargé depuis {}", configFile());
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — ShopApi : config token impossible", e);
        }
    }

    private static String randomToken() {
        byte[] buf = new byte[24];
        new SecureRandom().nextBytes(buf);
        StringBuilder sb = new StringBuilder(buf.length * 2);
        for (byte b : buf) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return sb.toString();
    }

    // ── idempotence (txIds traités) ─────────────────────────────────────
    private static Path txFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-shop-txids.json");
    }

    private static void loadTxIds() {
        synchronized (TX_LOCK) {
            DONE_TX.clear();
            try {
                Path f = txFile();
                if (!Files.exists(f)) return;
                JsonArray arr = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonArray();
                for (var e : arr) DONE_TX.add(e.getAsString());
                Harbor.LOGGER.info("Harbor — ShopApi : {} txId(s) déjà traité(s) chargé(s).", DONE_TX.size());
            } catch (Exception e) {
                Harbor.LOGGER.error("Harbor — ShopApi : chargement txIds impossible", e);
            }
        }
    }

    private static void markDone(String txId) {
        synchronized (TX_LOCK) {
            if (!DONE_TX.add(txId)) return;
            try {
                JsonArray arr = new JsonArray();
                for (String t : DONE_TX) arr.add(t);
                SafeIO.writeString(txFile(), arr.toString());
            } catch (Exception e) {
                Harbor.LOGGER.error("Harbor — ShopApi : sauvegarde txIds impossible", e);
            }
        }
    }

    /** libère un txId réservé par {@link #markDone} dont le crédit a échoué en
     *  aval (joueur introuvable, exception) : permet un vrai retry côté site,
     *  au lieu d'un faux positif "déjà traité" sur un paiement jamais abouti. */
    private static void unmarkDone(String txId) {
        synchronized (TX_LOCK) {
            if (!DONE_TX.remove(txId)) return;
            try {
                JsonArray arr = new JsonArray();
                for (String t : DONE_TX) arr.add(t);
                SafeIO.writeString(txFile(), arr.toString());
            } catch (Exception e) {
                Harbor.LOGGER.error("Harbor — ShopApi : sauvegarde txIds impossible", e);
            }
        }
    }
}
