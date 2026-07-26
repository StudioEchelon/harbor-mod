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

/**
 * CoinZ — LA monnaie de référence d'Harbor (boutique web, battlepass, /pay).
 * Solde PERSISTANT par UUID, fonctionne joueur HORS LIGNE (on stocke par UUID,
 * pas besoin d'être connecté). Persistance JSON dans le dossier du monde,
 * pattern {@link Votes}/{@link Portals}. Taux d'affichage : 1 € = 100 CoinZ.
 *
 * <p>API centrale : {@link #balance(UUID)}, {@link #add(UUID, long)},
 * {@link #trySpend(UUID, long)}, {@link #set(UUID, long)}. Toute mutation
 * sauvegarde (les montants sont rares — pas de storm d'écriture par tick).
 */
public final class CoinZ {

    /** symbole + couleur or de la DA (⛃ = jeton). */
    public static final String SYMBOL = "⛃";      // ⛃
    public static final int GOLD = 0xFFD060;           // or CoinZ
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

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        CoinZCommands.init();
    }

    // ── API ────────────────────────────────────────────────────────────
    public static long balance(UUID id) { return id == null ? 0 : BALANCES.getOrDefault(id, 0L); }

    /** ajoute (ou retire si négatif, borné à 0). Persiste. */
    public static synchronized long add(UUID id, long n) {
        if (id == null) return 0;
        long v = Math.max(0, balance(id) + n);
        BALANCES.put(id, v);
        save();
        return v;
    }

    /** dépense atomique : ne débite QUE si le solde suffit. Persiste. */
    public static synchronized boolean trySpend(UUID id, long n) {
        if (id == null || n < 0) return false;
        long v = balance(id);
        if (v < n) return false;
        BALANCES.put(id, v - n);
        save();
        return true;
    }

    /** fixe le solde (commande admin). Persiste. */
    public static synchronized long set(UUID id, long n) {
        if (id == null) return 0;
        long v = Math.max(0, n);
        BALANCES.put(id, v);
        save();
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
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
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
            for (var e : root.entrySet()) BALANCES.put(UUID.fromString(e.getKey()), e.getValue().getAsLong());
            Harbor.LOGGER.info("Harbor — CoinZ : {} solde(s) chargé(s).", BALANCES.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement CoinZ impossible", e);
        }
    }
}
