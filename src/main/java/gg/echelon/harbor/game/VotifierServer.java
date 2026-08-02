package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * VOTIFIER — le listener TCP qui reçoit les votes des sites de listing.
 *
 * <p>Les listings (top-serveurs.net, serveur-prive.net, serveurs-minecraft.org,
 * minecraft-mp.com…) n'appellent PAS de webhook HTTP : ils ouvrent une socket
 * TCP sur un port dédié et parlent le protocole <b>Votifier</b>. Ce fichier
 * implémente les deux versions, sans aucune dépendance externe (uniquement
 * {@code java.security} / {@code javax.crypto} du JDK).
 *
 * <h2>Protocole v1 (Votifier classique)</h2>
 * <ol>
 *   <li>Le serveur envoie sa salutation {@code "VOTIFIER 2 <challenge>\n"} —
 *       un client v1 n'en lit que le préfixe.</li>
 *   <li>Le client envoie <b>256 octets</b> chiffrés RSA-2048 PKCS#1 v1.5 avec
 *       la clé PUBLIQUE du serveur.</li>
 *   <li>Déchiffrement avec la clé privée →
 *       {@code "VOTE\n<service>\n<username>\n<address>\n<timestamp>\n"}.</li>
 * </ol>
 *
 * <h2>Protocole v2 (NuVotifier)</h2>
 * <ol>
 *   <li>Même salutation, le dernier jeton est le <b>challenge</b>.</li>
 *   <li>Le client envoie : magic {@code 0x733A} (2 o.), longueur (2 o.), puis
 *       un JSON {@code {"payload":"<json échappé>","signature":"<base64>"}}.</li>
 *   <li>{@code signature} = HMAC-SHA256 du payload BRUT avec le token partagé ;
 *       le payload contient {@code serviceName, username, address, timestamp,
 *       challenge} — le challenge doit être celui qu'on vient d'émettre.</li>
 *   <li>Réponse {@code {"status":"ok"}} (ou {@code error} + cause).</li>
 * </ol>
 * Les deux se distinguent sur les 2 premiers octets reçus : c'est le magic v2,
 * ou déjà le début du bloc RSA v1.
 *
 * <h2>Sécurité / robustesse</h2>
 * Ce port est exposé sur Internet. Donc : timeout de lecture 5 s, taille de
 * lecture strictement bornée, pool de threads borné, aucune exception ne
 * remonte hors du thread d'accept, refus silencieux mais journalisé des
 * signatures invalides, et jamais de secret dans les logs.
 *
 * <p><b>Saturation du pool</b> : une connexion acceptée mais rejetée par le
 * pool (au-delà de {@link #MAX_WORKERS}) DOIT être fermée explicitement par
 * le {@link java.util.concurrent.RejectedExecutionHandler} — un
 * {@code Runnable} rejeté n'est jamais exécuté, donc son
 * {@code finally { closeQuietly(conn); } } ne l'est pas non plus. Sans ça,
 * chaque connexion en trop fuit un descripteur de fichier indéfiniment
 * (épuisement des FD → crash du process). Une limite de connexions
 * simultanées par IP source complète cette protection.
 *
 * <p><b>Protocole v1 non authentifié</b> : v1 déchiffre avec la clé PRIVÉE
 * un bloc chiffré avec la clé PUBLIQUE — publiée volontairement sur les
 * sites de listing, donc non secrète. N'IMPORTE QUI peut donc forger un vote
 * v1 pour n'importe quel pseudo. {@code v1AllowedIps} (optionnel, dans
 * {@code votifier.json}) restreint v1 à une liste blanche d'IP quand elle
 * est renseignée ; v2 n'est pas concerné, il est authentifié par HMAC. Vide
 * (par défaut) = comportement historique, donc v1 reste forgeable — c'est un
 * choix documenté, pas un oubli : forcer une migration bloquante casserait
 * les serveurs déjà en prod sans configuration explicite.
 *
 * <h2>Fichiers</h2>
 * {@code config/harbor-votifier/} : {@code votifier.json} (port + token v2),
 * {@code public.key} (à coller sur les sites), {@code private.key}.
 */
public final class VotifierServer {

    /** port par défaut, surchargé par {@code config/harbor-votifier/votifier.json}. */
    public static final int DEFAULT_PORT = 8192;
    private static final String HOST = "0.0.0.0";

    /** délai de lecture d'une connexion (ms). */
    private static final int READ_TIMEOUT_MS = 5_000;
    /** taille maximale d'un paquet v2 (le vrai fait ~400 octets). */
    private static final int MAX_V2_LEN = 8_192;
    /** taille du bloc RSA v1 (2048 bits). */
    private static final int RSA_BLOCK = 256;
    /** connexions traitées simultanément — le trafic réel est de quelques votes/h. */
    private static final int MAX_WORKERS = 4;
    /** connexions simultanées tolérées par IP source — évite qu'une seule IP
     *  épuise {@link #MAX_WORKERS} et prive les autres listings du service. */
    private static final int MAX_CONN_PER_IP = 4;

    private static volatile ServerSocket socket;
    private static volatile Thread accept;
    private static ExecutorService workers;
    /** compteur de connexions actives par IP source (voir {@link #MAX_CONN_PER_IP}). */
    private static final Map<String, AtomicInteger> CONN_BY_IP = new ConcurrentHashMap<>();

    private static int port = DEFAULT_PORT;
    private static String token;
    private static PrivateKey privateKey;
    private static PublicKey publicKey;
    /** liste blanche d'IP pour le protocole v1 (non authentifié) — vide = pas
     *  de restriction (comportement historique). Voir javadoc de classe. */
    private static volatile Set<String> v1AllowedIps = Collections.emptySet();

    private static final SecureRandom RNG = new SecureRandom();
    private static final AtomicInteger WORKER_ID = new AtomicInteger();

    private VotifierServer() {}

    // ═══════════════════════════════════════════════════════════════════
    //  CYCLE DE VIE (calqué sur ShopApi)
    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { loadConfig(); start(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> stop());
    }

    private static void start() {
        if (privateKey == null || publicKey == null) {
            Harbor.LOGGER.error("Harbor — Votifier : pas de paire de clés, listener non démarré.");
            return;
        }
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(HOST, port), 32);
            socket = ss;
        } catch (IOException e) {
            Harbor.LOGGER.error("Harbor — Votifier : impossible d'écouter sur {}:{}", HOST, port, e);
            return;
        }

        workers = new ThreadPoolExecutor(0, MAX_WORKERS, 30L, TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                r -> {
                    Thread t = new Thread(r, "harbor-votifier-" + WORKER_ID.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                // saturation : DiscardPolicy n'exécute JAMAIS le Runnable rejeté, donc
                // jamais son "finally { closeQuietly(conn); }" — la socket resterait
                // ouverte indéfiniment (fuite de descripteurs, DoS distant). On ferme
                // donc explicitement ici via le wrapper ConnTask.
                (r, executor) -> {
                    if (r instanceof ConnTask task) task.release();
                    Harbor.LOGGER.debug("Harbor — Votifier : pool saturé, connexion refusée.");
                });

        Thread t = new Thread(VotifierServer::acceptLoop, "harbor-votifier-accept");
        t.setDaemon(true);
        accept = t;
        t.start();
        Harbor.LOGGER.info("Harbor — Votifier à l'écoute sur {}:{} (v1 RSA + v2 NuVotifier).", HOST, port);
    }

    private static void stop() {
        ServerSocket ss = socket;
        socket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) { }
        }
        if (workers != null) { workers.shutdownNow(); workers = null; }
        Thread t = accept;
        accept = null;
        if (t != null) t.interrupt();
        Harbor.LOGGER.info("Harbor — Votifier arrêté.");
    }

    /**
     * boucle d'acceptation. <b>AUCUNE exception ne doit en sortir</b> : une
     * connexion malformée, un scan de port ou une erreur système ne doivent ni
     * tuer le listener ni remonter au serveur.
     */
    private static void acceptLoop() {
        while (true) {
            ServerSocket ss = socket;
            if (ss == null || ss.isClosed()) return;
            Socket cl = null;
            try {
                cl = ss.accept();
                cl.setSoTimeout(READ_TIMEOUT_MS);
                cl.setTcpNoDelay(true);
                final Socket conn = cl;

                String ip = conn.getInetAddress() != null ? conn.getInetAddress().getHostAddress() : "?";
                AtomicInteger count = CONN_BY_IP.computeIfAbsent(ip, k -> new AtomicInteger());
                if (count.incrementAndGet() > MAX_CONN_PER_IP) {
                    count.decrementAndGet();
                    Harbor.LOGGER.debug("Harbor — Votifier : trop de connexions simultanées depuis {}, refusée.", ip);
                    closeQuietly(conn);
                    continue;
                }

                ExecutorService ex = workers;
                if (ex == null) {
                    count.decrementAndGet();
                    closeQuietly(conn);
                    return;
                }
                ex.execute(new ConnTask(conn, ip));
            } catch (Throwable t) {
                closeQuietly(cl);
                if (socket == null) return;             // arrêt normal
                if (Thread.currentThread().isInterrupted()) return;
                Harbor.LOGGER.debug("Harbor — Votifier : accept en échec ({}).",
                        t.getClass().getSimpleName());
                // petite pause : évite la boucle folle si le descripteur part en vrille
                try { Thread.sleep(200L); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    /**
     * enveloppe une connexion acceptée : porte la socket ET son IP source, pour
     * que le {@link java.util.concurrent.RejectedExecutionHandler} du pool
     * (saturation, voir {@link #start()}) puisse fermer la socket et libérer le
     * crédit {@link #CONN_BY_IP} même quand le {@code Runnable} n'est jamais
     * exécuté — sans ça la connexion fuit indéfiniment (descripteur de fichier
     * jamais libéré, compteur par IP jamais décrémenté).
     */
    private static final class ConnTask implements Runnable {
        final Socket conn;
        final String ip;

        ConnTask(Socket conn, String ip) {
            this.conn = conn;
            this.ip = ip;
        }

        @Override
        public void run() {
            try { handle(conn); }
            catch (Throwable t) {
                Harbor.LOGGER.debug("Harbor — Votifier : connexion abandonnée ({}).",
                        t.getClass().getSimpleName());
            }
            finally { release(); }
        }

        /** ferme la socket et libère le crédit de connexion de l'IP. Appelé soit
         *  à la fin du traitement normal, soit par le handler de rejet du pool. */
        void release() {
            closeQuietly(conn);
            AtomicInteger n = CONN_BY_IP.get(ip);
            if (n != null && n.decrementAndGet() <= 0) CONN_BY_IP.remove(ip, n);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  UNE CONNEXION
    // ═══════════════════════════════════════════════════════════════════

    private static void handle(Socket conn) throws IOException {
        String challenge = newChallenge();
        OutputStream out = conn.getOutputStream();
        // Salutation unique, identique à NuVotifier : les clients v1 ne lisent que
        // le préfixe « VOTIFIER » et ignorent le reste, les clients v2 y prennent
        // leur challenge. Une seule socket sert donc les deux protocoles.
        out.write(("VOTIFIER 2 " + challenge + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();

        DataInputStream in = new DataInputStream(conn.getInputStream());
        byte[] head = new byte[2];
        in.readFully(head);
        int magic = ((head[0] & 0xFF) << 8) | (head[1] & 0xFF);

        if (magic == 0x733A) {
            handleV2(in, out, challenge);
        } else {
            handleV1(in, out, head, conn.getInetAddress());
        }
    }

    // ── v1 : bloc RSA de 256 octets ─────────────────────────────────────
    private static void handleV1(DataInputStream in, OutputStream out, byte[] head,
                                  java.net.InetAddress remote) throws IOException {
        // v1 n'est pas authentifié (déchiffré avec la clé PRIVÉE, chiffré avec la
        // clé PUBLIQUE — publique, donc pas un secret) : voir javadoc de classe.
        // v1AllowedIps vide (par défaut) = pas de restriction, comportement
        // historique. Ne concerne pas v2 (authentifié par HMAC).
        Set<String> allowed = v1AllowedIps;
        if (!allowed.isEmpty()) {
            String ip = remote != null ? remote.getHostAddress() : null;
            if (ip == null || !allowed.contains(ip)) {
                Harbor.LOGGER.warn("Harbor — Votifier v1 : connexion refusée, IP {} absente de "
                        + "v1AllowedIps.", ip == null ? "?" : ip);
                return;
            }
        }

        byte[] block = new byte[RSA_BLOCK];
        block[0] = head[0];
        block[1] = head[1];
        in.readFully(block, 2, RSA_BLOCK - 2);

        String clear;
        try {
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.DECRYPT_MODE, privateKey);
            clear = new String(c.doFinal(block), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // clé publique erronée sur le site, ou simple scan de port
            Harbor.LOGGER.warn("Harbor — Votifier v1 : bloc indéchiffrable (clé publique du site erronée ?).");
            return;
        }

        String[] parts = clear.split("\n");
        if (parts.length < 3 || !"VOTE".equals(parts[0].trim())) {
            Harbor.LOGGER.warn("Harbor — Votifier v1 : bloc déchiffré mais mal formé, ignoré.");
            return;
        }
        String service = parts[1].trim();
        String user = parts[2].trim();
        String addr = parts.length > 3 ? parts[3].trim() : "";
        Votes.processVote(service, user, addr);
        // v1 n'attend pas de réponse ; certains clients apprécient un flush propre
        out.flush();
    }

    // ── v2 : paquet longueur + JSON signé HMAC-SHA256 ───────────────────
    private static void handleV2(DataInputStream in, OutputStream out, String challenge) throws IOException {
        int len = in.readUnsignedShort();
        if (len <= 0 || len > MAX_V2_LEN) {
            replyV2(out, false, "bad_length");
            return;
        }
        byte[] body = new byte[len];
        in.readFully(body);

        String service, user, addr;
        try {
            JsonObject env = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            String payload = str(env, "payload");
            String signature = str(env, "signature");
            if (payload.isEmpty() || signature.isEmpty()) { replyV2(out, false, "missing_fields"); return; }

            if (token == null || token.isEmpty()) { replyV2(out, false, "no_token"); return; }
            byte[] expected = hmac(token, payload);
            byte[] given;
            try { given = Base64.getDecoder().decode(signature); }
            catch (IllegalArgumentException bad) { replyV2(out, false, "bad_signature"); return; }
            // comparaison en temps constant
            if (!MessageDigest.isEqual(expected, given)) {
                Harbor.LOGGER.warn("Harbor — Votifier v2 : signature invalide (token du site erroné ?), vote refusé.");
                replyV2(out, false, "bad_signature");
                return;
            }

            JsonObject vote = JsonParser.parseString(payload).getAsJsonObject();
            String got = str(vote, "challenge");
            if (!challenge.equals(got)) {
                Harbor.LOGGER.warn("Harbor — Votifier v2 : challenge non concordant, vote refusé.");
                replyV2(out, false, "bad_challenge");
                return;
            }
            service = str(vote, "serviceName");
            user = str(vote, "username");
            addr = str(vote, "address");
        } catch (Exception e) {
            Harbor.LOGGER.warn("Harbor — Votifier v2 : paquet illisible, ignoré.");
            replyV2(out, false, "bad_packet");
            return;
        }

        Votes.processVote(service, user, addr);
        replyV2(out, true, null);
    }

    private static void replyV2(OutputStream out, boolean ok, String cause) {
        try {
            String json = ok ? "{\"status\":\"ok\"}"
                    : "{\"status\":\"error\",\"cause\":\"" + cause + "\"}";
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException ignored) { /* le site a raccroché : rien à faire */ }
    }

    private static byte[] hmac(String key, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private static String newChallenge() {
        byte[] b = new byte[16];
        RNG.nextBytes(b);
        return Base64.getEncoder().withoutPadding().encodeToString(b);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    // ═══════════════════════════════════════════════════════════════════
    //  CONFIG + CLÉS (générées au 1er lancement)
    // ═══════════════════════════════════════════════════════════════════

    private static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("harbor-votifier");
    }

    private static void loadConfig() {
        try {
            Path d = dir();
            Files.createDirectories(d);

            // ── port + token v2 ──
            Path cfg = d.resolve("votifier.json");
            if (Files.exists(cfg)) {
                JsonObject root = JsonParser.parseString(
                        Files.readString(cfg, StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("port")) port = root.get("port").getAsInt();
                token = str(root, "token");
                // v1AllowedIps : optionnel, absent/vide = pas de restriction (voir
                // javadoc de classe). Ne bloque jamais v2.
                if (root.has("v1AllowedIps") && root.get("v1AllowedIps").isJsonArray()) {
                    Set<String> ips = new HashSet<>();
                    for (var el : root.getAsJsonArray("v1AllowedIps")) {
                        if (el.isJsonNull()) continue;
                        String s = el.getAsString().trim();
                        if (!s.isEmpty()) ips.add(s);
                    }
                    v1AllowedIps = ips;
                } else {
                    v1AllowedIps = Collections.emptySet();
                }
            }
            if (token == null || token.isEmpty()) {
                token = hex(32);
                JsonObject root = new JsonObject();
                root.addProperty("port", port);
                root.addProperty("token", token);
                root.add("v1AllowedIps", new JsonArray());
                root.addProperty("_note", "port = port TCP Votifier (à ouvrir sur le VPS). "
                        + "token = secret NuVotifier v2 à coller sur les sites qui le demandent. "
                        + "La clé publique (v1) est dans public.key. "
                        + "v1AllowedIps = liste blanche d'IP optionnelle pour le protocole v1 "
                        + "(non authentifié, forgeable par quiconque a la clé publique — "
                        + "elle est publiée sur les sites de listing). Laisser vide = comportement "
                        + "historique (v1 ouvert à tous, comme v2 sans lui). Ne concerne pas v2 "
                        + "(authentifié par HMAC).");
                SafeIO.writeString(cfg, root.toString());
                Harbor.LOGGER.info("Harbor — Votifier : configuration générée dans {}", cfg);
            }
            if (port < 1 || port > 65535) {
                Harbor.LOGGER.warn("Harbor — Votifier : port {} invalide, retour à {}.", port, DEFAULT_PORT);
                port = DEFAULT_PORT;
            }

            // ── paire RSA 2048 ──
            Path pub = d.resolve("public.key");
            Path priv = d.resolve("private.key");
            if (Files.exists(pub) && Files.exists(priv)) {
                byte[] pubB = Base64.getMimeDecoder().decode(Files.readString(pub, StandardCharsets.UTF_8));
                byte[] privB = Base64.getMimeDecoder().decode(Files.readString(priv, StandardCharsets.UTF_8));
                KeyFactory kf = KeyFactory.getInstance("RSA");
                publicKey = kf.generatePublic(new X509EncodedKeySpec(pubB));
                privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(privB));
                Harbor.LOGGER.info("Harbor — Votifier : paire de clés chargée depuis {}", d);
            } else {
                KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
                g.initialize(2048, RNG);
                KeyPair kp = g.generateKeyPair();
                publicKey = kp.getPublic();
                privateKey = kp.getPrivate();
                SafeIO.writeString(pub, Base64.getEncoder().encodeToString(publicKey.getEncoded()));
                SafeIO.writeString(priv, Base64.getEncoder().encodeToString(privateKey.getEncoded()));
                Harbor.LOGGER.info("Harbor — Votifier : paire RSA 2048 générée. "
                        + "Clé PUBLIQUE à coller sur les sites de listing → {}", pub);
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Harbor — Votifier : configuration/clés impossibles", e);
        }
    }

    private static String hex(int bytes) {
        byte[] b = new byte[bytes];
        RNG.nextBytes(b);
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xF, 16))
                .append(Character.forDigit(x & 0xF, 16));
        return sb.toString();
    }
}
