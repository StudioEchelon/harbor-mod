package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * PROGRESSION — le score composite « des plus avancés », affiché en tête des
 * {@link Leaderboards}. La RICHESSE n'y entre pas (elle a son propre tableau :
 * être avancé ≠ être riche).
 *
 * <h2>Formule (recalculable à la demande — fonction PURE des systèmes)</h2>
 * <pre>
 *   métiers    Σ niveaux des 5 métiers × 4     (max 250 niv → 1000 pts)  le grind quotidien
 *   succès     débloqués × 8                   (100 succès  →  800 pts)  la largeur du jeu couvert
 *   battlepass palier × 5                      (90 paliers  →  450 pts)  l'assiduité de saison
 *   recherche  nœuds PR × 10                   (~30 nœuds   →  300 pts)  l'arbre technologique
 *   coque      (palier − 1) × 40               (5 paliers   →  160 pts)  −1 : tout le monde naît au palier 1
 *   prestige   étoiles × 60                    rare et coûteux → gros poids unitaire
 *   donjons    TYPES de donjons terminés × 30  (10 types    →  300 pts)  la variété, pas le farm
 *   journal    objectifs du logbook × 15       (~20 obj.    →  300 pts)  les jalons d'exploration
 * </pre>
 * Les poids normalisent chaque source vers un plafond comparable (300–1000 pts)
 * proportionnel au temps d'investissement, pour qu'aucune ne domine seule.
 *
 * <h2>Cycle de calcul</h2>
 * Jamais de scan des hors-ligne : recalcul à la CONNEXION, à l'ouverture de
 * l'écran, et 1×/min pour les connectés ({@link Perf#tick}). Les hors-ligne
 * gardent leur dernier score connu (persistance JSON légère, pattern
 * {@link CoinZ} : flush coalescé 1×/min). Les BOTS reçoivent un score plausible
 * FIXE (déterministe par UUID), plafonné sous le meilleur vrai joueur — même
 * traitement anti-n°1 que leur solde d'Or dans {@link Bots}.
 *
 * <p>NOTE battlepass : {@link BattlePass} est gelé (lecture seule) et n'expose
 * aucun accesseur de palier par joueur. On lit son état par réflexion (champ
 * {@code DATA}, {@code Entry.xp}) et on rejoue la courbe publique
 * {@link BattlePass#xpNeed(int)}. En cas d'échec (refactor futur), la
 * contribution battlepass tombe à 0 sans casser le classement.</p>
 */
public final class Progression {

    // ── pondérations (voir javadoc de classe) ──────────────────────────
    public static final int W_JOBS = 4, W_ACH = 8, W_BP = 5, W_RESEARCH = 10,
            W_HULL = 40, W_PRESTIGE = 60, W_DUNGEON = 30, W_LOGBOOK = 15;

    /** marge sous le meilleur vrai joueur pour le plafond des bots (cf. Bots). */
    private static final int BOT_MARGIN = 40;

    /** décomposition du score — chaque terme est déjà pondéré (en points). */
    public record Parts(int jobs, int ach, int bp, int research, int hull,
                        int prestige, int dungeons, int logbook) {
        public int total() { return jobs + ach + bp + research + hull + prestige + dungeons + logbook; }

        /** détail serveur (tooltip client, séparateur « · »). */
        public String detail() {
            return "Métiers " + jobs + " · Succès " + ach + " · Battlepass " + bp
                    + " · Recherche " + research + " · Coque " + hull
                    + " · Prestige " + prestige + " · Donjons " + dungeons
                    + " · Journal " + logbook;
        }
    }

    /** meilleur score CONNU par joueur (connectés rafraîchis, hors-ligne figés). */
    private record Entry(String name, int score, String detail) {}

    private static final Map<UUID, Entry> SCORES = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    private Progression() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // recalcul à la connexion : le joueur revient classé à jour immédiatement.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> refresh(handler.player));

        // 1×/min pour les connectés (décalé de 600 ticks pour ne pas tomber sur le
        // même tick que les flushs CoinZ/Gold) + score plausible des bots + flush.
        Perf.tick("progression", srv -> {
            if (srv.getTicks() % 1200 != 600) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) refresh(pl);
            seedBots();
            if (dirty) { dirty = false; save(); }
        });
    }

    // ── calcul (fonction pure : lit les systèmes, ne stocke rien) ──────
    /** score complet d'un joueur EN LIGNE (le logbook exige l'entité). */
    public static Parts compute(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        int jobs = 0;
        for (Jobs.Job j : Jobs.Job.values()) jobs += Jobs.level(id, j);
        int logDone = 0;
        for (int i = 0; i < Logbook.QUESTS.length; i++) if (Logbook.isDone(pl, i)) logDone++;
        int dgTypes = 0;
        for (int c : DungeonStats.clearsByType(id)) if (c > 0) dgTypes++;
        return new Parts(
                jobs * W_JOBS,
                Achievements.doneCount(id) * W_ACH,
                bpTier(id) * W_BP,
                Research.totalUnlocked(id) * W_RESEARCH,
                (HullTiers.level(id) - 1) * W_HULL,
                Prestige.stars(id) * W_PRESTIGE,
                dgTypes * W_DUNGEON,
                logDone * W_LOGBOOK);
    }

    /** recalcule et mémorise le score d'un joueur en ligne. */
    public static void refresh(ServerPlayerEntity pl) {
        if (pl == null || Bots.isBot(pl.getUuid())) return;
        Parts p = compute(pl);
        Entry cur = SCORES.get(pl.getUuid());
        Entry next = new Entry(pl.getGameProfile().getName(), p.total(), p.detail());
        if (!next.equals(cur)) { SCORES.put(pl.getUuid(), next); dirty = true; }
    }

    // ── lecture pour l'affichage ───────────────────────────────────────
    /** classement décroissant : {uuid, pseudo, score, détail} — hors-ligne inclus. */
    public static List<Object[]> topList(int limit) {
        List<Map.Entry<UUID, Entry>> es = new ArrayList<>(SCORES.entrySet());
        es.sort((a, b) -> Integer.compare(b.getValue().score(), a.getValue().score()));
        List<Object[]> out = new ArrayList<>();
        for (var e : es) {
            if (out.size() >= limit) break;
            if (e.getValue().score() <= 0) continue;
            out.add(new Object[]{e.getKey(), e.getValue().name(), e.getValue().score(), e.getValue().detail()});
        }
        return out;
    }

    /** rang complet (1 = premier), 0 si score nul/inconnu — pattern {@link Gold#rank}. */
    public static int rank(UUID id) {
        Entry mine = SCORES.get(id);
        if (mine == null || mine.score() <= 0) return 0;
        int r = 1;
        for (var e : SCORES.entrySet()) {
            if (e.getKey().equals(id)) continue;
            if (e.getValue().score() > mine.score()) r++;
        }
        return r;
    }

    public static int score(UUID id) { Entry e = SCORES.get(id); return e == null ? 0 : e.score(); }
    public static String detail(UUID id) { Entry e = SCORES.get(id); return e == null ? "" : e.detail(); }

    // ── bots : score plausible FIXE, plafonné sous le meilleur vrai joueur ──
    /** attribue une fois pour toutes un score déterministe aux bots déjà vus au
     *  baltop (mêmes UUID que leur solde d'Or). Fixe : jamais recalculé ensuite. */
    private static void seedBots() {
        int bestReal = 0;
        for (var e : SCORES.entrySet())
            if (!Bots.isBot(e.getKey())) bestReal = Math.max(bestReal, e.getValue().score());
        int cap = bestReal - BOT_MARGIN;
        if (cap <= 0) return;                                  // pas encore de vrai joueur classé
        for (Object[] row : Gold.top(64)) {
            UUID id = (UUID) row[0];
            if (!Bots.isBot(id) || SCORES.containsKey(id)) continue;
            // hash → [40 %, 90 %] du plafond : plausible, stable, jamais n°1.
            long h = id.getMostSignificantBits() ^ id.getLeastSignificantBits();
            int sc = (int) (cap * (0.40 + 0.50 * ((h & 0xFFFF) / 65535.0)));
            SCORES.put(id, new Entry(String.valueOf(row[1]), sc, plausibleDetail(sc)));
            dirty = true;
        }
    }

    /** décompose un score de bot en sources plausibles (granularité des poids). */
    private static String plausibleDetail(int sc) {
        int jobs = sc * 40 / 100 / W_JOBS * W_JOBS;
        int ach = sc * 25 / 100 / W_ACH * W_ACH;
        int bp = sc * 15 / 100 / W_BP * W_BP;
        int res = sc * 10 / 100 / W_RESEARCH * W_RESEARCH;
        int log = (sc - jobs - ach - bp - res) / W_LOGBOOK * W_LOGBOOK;
        int rest = sc - jobs - ach - bp - res - log;           // reliquat → métiers (pas de perte)
        jobs += rest / W_JOBS * W_JOBS;
        return new Parts(jobs, ach, bp, res, 0, 0, 0, log).detail();
    }

    // ── battlepass par réflexion (BattlePass gelé, cf. javadoc) ────────
    private static Field bpData, bpXp;
    private static boolean bpBroken;

    private static int bpTier(UUID id) {
        if (bpBroken) return 0;
        try {
            if (bpData == null) {
                bpData = BattlePass.class.getDeclaredField("DATA");
                bpData.setAccessible(true);
            }
            Object e = ((Map<?, ?>) bpData.get(null)).get(id);
            if (e == null) return 0;
            if (bpXp == null) {
                bpXp = e.getClass().getDeclaredField("xp");
                bpXp.setAccessible(true);
            }
            long xp = bpXp.getLong(e);
            // rejoue la courbe publique xpNeed (tierOf est privé).
            long rest = xp;
            for (int i = 0; i < BattlePass.TIER_COUNT; i++) {
                int need = BattlePass.xpNeed(i);
                if (rest < need) return i;
                rest -= need;
            }
            return BattlePass.TIER_COUNT;
        } catch (Throwable t) {
            bpBroken = true;
            Harbor.LOGGER.warn("Progression : lecture battlepass impossible — contribution 0.", t);
            return 0;
        }
    }

    // ── persistance JSON dossier monde (pattern CoinZ) ─────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_progression.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : SCORES.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("n", e.getValue().name());
            o.addProperty("s", e.getValue().score());
            o.addProperty("d", e.getValue().detail());
            root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde Progression impossible", e);
        }
    }

    private static void load() {
        SCORES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                SCORES.put(UUID.fromString(e.getKey()), new Entry(
                        o.get("n").getAsString(), o.get("s").getAsInt(), o.get("d").getAsString()));
            }
            Harbor.LOGGER.info("Harbor — Progression : {} score(s) chargé(s).", SCORES.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement Progression impossible", e);
        }
    }
}
