package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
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
 * CoinZ — la monnaie PREMIUM d'Harbor (équivalent gemmes de Clash Royale /
 * Robux) : boutique web (1 € = 100 CoinZ), récompenses de vote, cosmétiques,
 * rangées payantes du battlepass. Le quotidien du jeu (shop, HDV, loto, /pay…)
 * tourne sur {@link Gold} — AUCUN état partagé, aucune conversion Or → CoinZ.
 * Solde PERSISTANT par UUID, fonctionne joueur HORS LIGNE (on stocke par UUID,
 * pas besoin d'être connecté). Persistance JSON dans le dossier du monde,
 * pattern {@link Votes}/{@link Portals}.
 *
 * <p>API centrale : {@link #balance(UUID)}, {@link #add(UUID, long)},
 * {@link #trySpend(UUID, long)}, {@link #set(UUID, long)}. Toute mutation
 * sauvegarde (les montants sont rares — pas de storm d'écriture par tick).
 */
public final class CoinZ {

    /** DA premium : ◆ lilas (l'or ⛃/0xFFD060 est passé à {@link Gold} — les
     *  deux monnaies ne doivent JAMAIS se confondre à l'écran). Le champ garde
     *  son nom historique {@code GOLD} pour ne pas casser les appels en cours. */
    public static final String SYMBOL = "❖";      // gemme premium
    public static final int GOLD = 0xB2A2E8;           // lilas premium (HarborUi.LILAC)
    public static final int CENTS_PER_EURO = 100;      // 1 € = 100 CoinZ

    private static final Map<UUID, Long> BALANCES = new HashMap<>();
    /** alias de noms hors-usercache (ex : faux joueurs / bots) pour l'affichage. */
    private static final Map<UUID, String> ALIASES = new HashMap<>();
    private static MinecraftServer server;

    private CoinZ() {}

    /** enregistre un pseudo affichable pour un UUID absent de l'usercache (bots). */
    public static void registerAlias(UUID id, String name) {
        if (id != null && name != null && !name.isEmpty()) ALIASES.put(id, name);
    }

    /** une mutation de solde attend d'être écrite (cf. flush périodique). */
    private static volatile boolean dirty;

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        // PERF : avant, CHAQUE mutation de solde réécrivait tout le fichier, sur le
        // thread serveur. Les boucles de récompense (world-events, bots, cargo)
        // faisaient donc N réécritures complètes dans un seul tick, d'un fichier qui
        // grossit à vie. On coalesce : au plus 1 écriture par minute.
        Perf.tick("coinz", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });
        CoinZCommands.init();
    }

    /** écriture immédiate — réservée aux chemins où la durabilité compte (boutique). */
    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    // ── API ────────────────────────────────────────────────────────────
    public static long balance(UUID id) { return id == null ? 0 : BALANCES.getOrDefault(id, 0L); }

    /** ajoute (ou retire si négatif, borné à 0). Persiste. */
    public static synchronized long add(UUID id, long n) {
        if (id == null) return 0;
        long v = Math.max(0, balance(id) + n);
        BALANCES.put(id, v);
        // hooks succès « monnaie gagnée/dépensée en jouant » : déplacés vers
        // Gold (c'est l'Or qui se gagne en jouant, pas le premium).
        dirty = true;
        return v;
    }

    /** dépense atomique : ne débite QUE si le solde suffit. Persiste. */
    public static synchronized boolean trySpend(UUID id, long n) {
        if (id == null || n < 0) return false;
        long v = balance(id);
        if (v < n) return false;
        BALANCES.put(id, v - n);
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

    /** affichage stylé « ⛃ 1 250 CoinZ ». */
    public static Text display(long n) {
        return Text.literal(SYMBOL + " ").setStyle(Chat.style(GOLD))
                .append(Text.literal(format(n) + " CoinZ").setStyle(Chat.style(GOLD)));
    }

    public static String format(long n) {
        // séparateur de milliers (espace fine) pour la lisibilité
        String s = Long.toString(Math.abs(n));
        StringBuilder b = new StringBuilder();
        int c = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            b.append(s.charAt(i));
            if (++c % 3 == 0 && i > 0) b.append(' ');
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

    /**
     * rang du joueur dans le classement décroissant (1 = premier). 0 si solde
     * nul ou inconnu.
     *
     * <p>Ajout minimal pour l'écran {@code /coinz} : {@link #top(int)} tronque à
     * N et ne dit donc rien d'un joueur situé hors du top affiché — il faut
     * pouvoir épingler sa propre ligne avec son vrai rang.</p>
     */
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

    /** résout pseudo → UUID (en ligne, puis usercache). null si inconnu. */
    public static UUID resolve(String name) {
        if (name == null || name.isEmpty() || server == null) return null;
        ServerPlayerEntity pl = server.getPlayerManager().getPlayer(name);
        if (pl != null) return pl.getUuid();
        if (server.getUserCache() != null) {
            var opt = server.getUserCache().findByName(name);
            if (opt.isPresent()) return opt.get().getId();
        }
        return null;
    }

    public static String nameOf(UUID id) {
        if (server == null || id == null) return id == null ? "?" : id.toString().substring(0, 8);
        ServerPlayerEntity pl = server.getPlayerManager().getPlayer(id);
        if (pl != null) return pl.getGameProfile().getName();
        if (server.getUserCache() != null) {
            var opt = server.getUserCache().getByUuid(id);
            if (opt.isPresent()) return opt.get().getName();
        }
        String alias = ALIASES.get(id);
        if (alias != null) return alias;
        return id.toString().substring(0, 8);
    }

    public static MinecraftServer server() { return server; }

    // ── persistance JSON dossier monde ─────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_coinz.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : BALANCES.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde CoinZ impossible", e);
        }
    }

    private static void load() {
        BALANCES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                // une entrée illisible ne doit pas faire perdre le solde de TOUT LE MONDE —
                // CoinZ est de l'argent réel dépensé.
                try {
                    BALANCES.put(UUID.fromString(e.getKey()), e.getValue().getAsLong());
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — CoinZ : entrée illisible ignorée ({}) : {}", e.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — CoinZ : {} solde(s) chargé(s).", BALANCES.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement CoinZ impossible", e);
        }
    }
}
