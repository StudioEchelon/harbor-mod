package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import gg.echelon.harbor.util.SafeIO;

/**
 * L'OR — la monnaie de PROGRESSION d'Harbor (équivalent « or » de Clash
 * Royale). Tout ce qui se gagne et se dépense EN JOUANT passe par ici :
 * shop, HDV, loto, primes de donjon, events, voyages, bourse, /pay.
 * Les {@link CoinZ} restent la monnaie PREMIUM (boutique web, votes,
 * cosmétiques, battlepass payant) — AUCUN état partagé entre les deux,
 * et aucune conversion Or → CoinZ.
 *
 * <p>Copie fidèle du pattern {@link CoinZ} : solde persistant par UUID
 * (JSON séparé {@code harbor_gold.json}, SafeIO, flush coalescé 1×/min).
 * Les utilitaires d'identité (résolution pseudo↔UUID, alias bots) sont
 * DÉLÉGUÉS à {@link CoinZ} : ce sont des annuaires de noms, pas des
 * soldes — un seul registre suffit pour les deux monnaies.</p>
 *
 * <p><b>Migration</b> : au premier démarrage (pas de {@code harbor_gold.json}),
 * chaque joueur reçoit en Or une copie 1:1 de son solde CoinZ actuel (les
 * soldes de test ont été gagnés en jouant) — les CoinZ ne sont PAS vidés.</p>
 *
 * <p><b>DA</b> : symbole {@code ⛃} (pièces, déjà rendu par la fonte par
 * défaut) en OR {@code 0xFFD060} — l'ancienne identité visuelle des CoinZ,
 * héritée par l'Or puisque c'est désormais LA monnaie du quotidien. Les
 * CoinZ premium prennent {@code ◆} lilas (cf. {@link CoinZ#SYMBOL}).</p>
 */
public final class Gold {

    /** symbole + couleur or de la DA (⛃ = pièces). */
    public static final String SYMBOL = "⛃";
    public static final int COLOR = 0xFFD060;          // or

    private static final Map<UUID, Long> BALANCES = new HashMap<>();
    private static MinecraftServer server;

    private Gold() {}

    /** une mutation de solde attend d'être écrite (cf. flush périodique). */
    private static volatile boolean dirty;

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        // même coalescing que CoinZ : au plus 1 écriture par minute.
        Perf.tick("gold", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });
    }

    /** écriture immédiate — réservée aux chemins où la durabilité compte (shop, loto). */
    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    // ── API (miroir exact de CoinZ) ────────────────────────────────────
    public static long balance(UUID id) { return id == null ? 0 : BALANCES.getOrDefault(id, 0L); }

    /** ajoute (ou retire si négatif, borné à 0). Persiste.
     *  Porte les hooks succès « monnaie gagnée en jouant » (déplacés depuis
     *  CoinZ : c'est l'Or qui se gagne en jouant désormais). */
    public static synchronized long add(UUID id, long n) {
        if (id == null) return 0;
        long v = Math.max(0, balance(id) + n);
        BALANCES.put(id, v);
        if (n > 0) Achievements.onCoinzEarned(id, n);
        dirty = true;
        return v;
    }

    /** dépense atomique : ne débite QUE si le solde suffit. Persiste. */
    public static synchronized boolean trySpend(UUID id, long n) {
        if (id == null || n < 0) return false;
        long v = balance(id);
        if (v < n) return false;
        BALANCES.put(id, v - n);
        Achievements.onCoinzSpent(id, n);
        dirty = true;
        return true;
    }

    /** fixe le solde (commande admin). Persiste. */
    public static synchronized long set(UUID id, long n) {
        if (id == null) return 0;
        long v = Math.max(0, n);
        BALANCES.put(id, v);
        dirty = true;
        return v;
    }

    /** affichage stylé « ⛃ 1 250 Or ». */
    public static Text display(long n) {
        return Text.literal(SYMBOL + " ").setStyle(Chat.style(COLOR))
                .append(Text.literal(format(n) + " Or").setStyle(Chat.style(COLOR)));
    }

    public static String format(long n) {
        // séparateur de milliers (espace) pour la lisibilité
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            b.append(s.charAt(i));
            if (++c % 3 == 0 && i > 0) b.append(' ');
        }
        return (n < 0 ? "-" : "") + b.reverse();
    }

    /** classement décroissant : (uuid, pseudo, solde) — inclut les hors ligne connus. */
    public static List<Object[]> top(int limit) {
        List<Map.Entry<UUID, Long>> entries = new ArrayList<>(BALANCES.entrySet());
        entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<Object[]> out = new ArrayList<>();
        for (Map.Entry<UUID, Long> e : entries) {
            if (out.size() >= limit) break;
            if (e.getValue() <= 0) continue;
            out.add(new Object[]{e.getKey(), nameOf(e.getKey()), e.getValue()});
        }
        return out;
    }

    /** rang du joueur dans le classement complet (1 = premier). 0 si solde nul. */
    public static synchronized int rank(UUID id) {
        long mine = balance(id);
        if (mine <= 0) return 0;
        int r = 1;
        for (Map.Entry<UUID, Long> e : BALANCES.entrySet()) {
            if (e.getKey().equals(id)) continue;
            if (e.getValue() > mine) r++;
        }
        return r;
    }

    // ── identité : DÉLÉGUÉ à CoinZ (annuaire partagé, pas un solde) ────
    public static void registerAlias(UUID id, String name) { CoinZ.registerAlias(id, name); }
    public static UUID resolve(String name) { return CoinZ.resolve(name); }
    public static String nameOf(UUID id) { return CoinZ.nameOf(id); }
    public static MinecraftServer server() { return server; }

    // ── persistance JSON dossier monde ─────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_gold.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : BALANCES.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde Or impossible", e);
        }
    }

    private static void load() {
        BALANCES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) { migrateFromCoinz(); return; }
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                try {
                    BALANCES.put(UUID.fromString(e.getKey()), e.getValue().getAsLong());
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — Or : entrée illisible ignorée ({}) : {}", e.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — Or : {} solde(s) chargé(s).", BALANCES.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement Or impossible", e);
        }
    }

    /**
     * PREMIER démarrage avec l'Or : les soldes CoinZ existants ont été gagnés
     * en jouant → on initialise l'Or de chacun à son solde CoinZ (copie 1:1,
     * lue directement dans {@code harbor_coinz.json} pour ne pas dépendre de
     * l'ordre d'init), SANS toucher aux CoinZ. Écrit tout de suite : la
     * migration ne doit pas se rejouer si le serveur coupe avant le flush.
     */
    private static void migrateFromCoinz() {
        try {
            Path coinz = server.getSavePath(WorldSavePath.ROOT).resolve("harbor_coinz.json");
            if (Files.exists(coinz)) {
                JsonObject root = JsonParser.parseString(Files.readString(coinz, StandardCharsets.UTF_8)).getAsJsonObject();
                for (var e : root.entrySet()) {
                    try {
                        BALANCES.put(UUID.fromString(e.getKey()), e.getValue().getAsLong());
                    } catch (Exception bad) {
                        Harbor.LOGGER.warn("Harbor — migration Or : entrée illisible ignorée ({}) : {}",
                                e.getKey(), bad.toString());
                    }
                }
            }
            save();
            Harbor.LOGGER.info("Harbor — Or : MIGRATION initiale, {} solde(s) copié(s) 1:1 depuis les CoinZ (harbor_coinz.json → harbor_gold.json, CoinZ inchangés).", BALANCES.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Migration CoinZ → Or impossible", e);
        }
    }
}
