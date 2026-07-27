package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * RÉPUTATION DE FACTION — PHASE 3, l'aboutissement du cargo. Le loot rapporté au
 * Comptoir ({@link Cargo#deposit}) et les contrats accomplis ({@link Voyages})
 * remplissent la jauge de la faction ACHETEUSE. Trois maisons, calquées sur les
 * types de contrats de la Phase 2 :
 * <ul>
 *   <li>NAUFRAGEURS — épaves &amp; plongée (WRECK / DIVE) ;</li>
 *   <li>CHASSEURS DE PRIMES — chasse &amp; capture vivante (BOUNTY / CAPTURE) ;</li>
 *   <li>CARTOGRAPHES — trésors &amp; pêche (TREASURE / FISH).</li>
 * </ul>
 *
 * <p>Les points sont persistés PAR JOUEUR et PAR FACTION (JSON dossier monde,
 * pattern {@link CoinZ}/{@link Voyages}). Les PALIERS (0→4) débloquent : les
 * contrats ✦✦✦ ({@link Voyages#accept}), l'accès aux paliers de coque
 * ({@link HullTiers}) et un hook cosmétique « skin de voile »
 * ({@link #sailSkinTier}). Autorité 100 % serveur.</p>
 */
public final class Reputation {

    /** L'ordinal voyage dans la persistance et les mappings — NE PAS réordonner. */
    public enum Faction { WRECKERS, BOUNTY, CARTOGRAPHERS }

    public static final int COUNT = Faction.values().length;
    public static final int MAX_TIER;

    /** seuils de points pour atteindre le palier i (index = palier). */
    private static final int[] TIER_MIN = {0, 120, 360, 800, 1600};

    static { MAX_TIER = TIER_MIN.length - 1; }

    /** accents DA par faction (icône + couleur). */
    private static final String[] ICON = {"☠", "⚔", "🗺"};
    private static final int[] COLOR = {0x8FD8FF, 0xE0645A, 0xFFD060};

    private static final Map<UUID, int[]> DATA = new HashMap<>();
    private static MinecraftServer server;

    private Reputation() {}

    /** une modification attend d'être écrite (flush périodique, cf. init()). */
    private static boolean dirty;

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // PERF : add() réécrivait tout le fichier. Il est appelé DANS des boucles
        // de récompense (WorldEvents sur tous les participants, Cargo, Voyages) →
        // N écritures disque synchrones dans un seul tick. On coalesce.
        Perf.tick("reputation", srv -> {
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        // /reputation fusionne dans l'écran COMPTOIR (onglet Factions, tab 1).
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("reputation")
                        .executes(ctx -> {
                            Cargo.sendComptoir(ctx.getSource().getPlayer(), true, (byte) 1);
                            return 1;
                        })));
    }

    // ── API lecture ─────────────────────────────────────────────────────
    private static int[] get(UUID id) { return DATA.computeIfAbsent(id, k -> new int[COUNT]); }

    public static int points(UUID id, Faction f) {
        return id == null ? 0 : get(id)[f.ordinal()];
    }

    /** seuil de points requis pour atteindre le palier {@code tier} (0..MAX_TIER).
     *  Public : lu par le Comptoir pour dessiner les jauges de réputation. */
    public static int tierMin(int tier) {
        return TIER_MIN[Math.max(0, Math.min(MAX_TIER, tier))];
    }

    /** palier atteint pour un total de points donné (0..MAX_TIER). */
    public static int tierOf(int points) {
        int t = 0;
        for (int i = 1; i < TIER_MIN.length; i++) if (points >= TIER_MIN[i]) t = i;
        return t;
    }

    public static int tier(UUID id, Faction f) { return tierOf(points(id, f)); }

    /** meilleur palier toutes factions confondues (gate d'accès aux coques). */
    public static int bestTier(UUID id) {
        int best = 0;
        for (Faction f : Faction.values()) best = Math.max(best, tier(id, f));
        return best;
    }

    /** hook cosmétique : palier de skin de voile débloqué par la faction. */
    public static int sailSkinTier(UUID id, Faction f) { return tier(id, f); }

    public static String icon(Faction f) { return ICON[f.ordinal()]; }
    public static int color(Faction f) { return COLOR[f.ordinal()]; }
    public static String nameKey(Faction f) { return "harbor.faction.name." + f.name().toLowerCase(); }
    public static String tierKey(int tier) { return "harbor.faction.tier." + tier; }

    /** faction acheteuse liée à un type de contrat (voyages Phase 2). */
    public static Faction ofContract(Voyages.Type type) {
        return switch (type) {
            case WRECK, DIVE -> Faction.WRECKERS;
            case BOUNTY, CAPTURE -> Faction.BOUNTY;
            case TREASURE, FISH -> Faction.CARTOGRAPHERS;
        };
    }

    // ── API écriture (cérémonie centralisée) ────────────────────────────
    /**
     * Crédite {@code amount} points à une faction et joue la CÉRÉMONIE :
     * message + barre qui se remplit + son (fanfare renforcée si palier gagné).
     * Persiste. Appelé par le Comptoir et par la complétion de contrat.
     */
    public static void add(ServerPlayerEntity pl, Faction f, int amount) {
        if (pl == null || amount <= 0) return;
        int[] arr = get(pl.getUuid());
        int before = arr[f.ordinal()];
        int tierBefore = tierOf(before);
        arr[f.ordinal()] = before + amount;
        int after = arr[f.ordinal()];
        int tierAfter = tierOf(after);
        dirty = true;

        MutableText line = Text.literal(ICON[f.ordinal()] + " ").setStyle(Chat.style(COLOR[f.ordinal()]))
                .append(Text.translatable(nameKey(f)).setStyle(Chat.style(COLOR[f.ordinal()])))
                .append(Text.literal("  +" + amount).setStyle(Chat.style(0x5AE68C)));
        pl.sendMessage(line, false);
        pl.sendMessage(bar(after, f), false);

        if (tierAfter > tierBefore) {
            pl.sendMessage(Text.translatable("harbor.faction.rankup",
                    Text.translatable(nameKey(f)),
                    Text.translatable(tierKey(tierAfter))).setStyle(Chat.style(0xFFD060)), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.8f, 1.1f);
        } else {
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.2f);
        }
    }

    /** barre ▰▱ vers le palier suivant (pleine au palier max). */
    private static MutableText bar(int points, Faction f) {
        int tier = tierOf(points);
        float frac;
        String tail;
        if (tier >= MAX_TIER) {
            frac = 1f;
            tail = "  ✦ MAX";
        } else {
            int lo = TIER_MIN[tier], hi = TIER_MIN[tier + 1];
            frac = Math.max(0f, Math.min(1f, (points - lo) / (float) (hi - lo)));
            tail = "  " + points + " / " + hi;
        }
        int filled = Math.round(frac * 12);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 12; i++) b.append(i < filled ? "▰" : "▱");
        return Text.literal("  ").append(Text.literal(b.toString()).setStyle(Chat.style(COLOR[f.ordinal()])))
                .append(Text.literal(tail).setStyle(Chat.style(0x9AB0C8)));
    }

    /** remise à zéro de la réputation d'un joueur (Grand Départ, {@link Prestige}). */
    public static void reset(UUID id) {
        if (id == null) return;
        DATA.remove(id);
        save();
    }

    /** classement décroissant (name, total de points toutes factions) — {@link Leaderboards}. */
    public static java.util.List<Object[]> topList(int limit) {
        java.util.List<Map.Entry<UUID, int[]>> sorted = new java.util.ArrayList<>(DATA.entrySet());
        sorted.sort((a, b) -> total(b.getValue()) - total(a.getValue()));
        java.util.List<Object[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
            int t = total(sorted.get(i).getValue());
            if (t <= 0) break;
            out.add(new Object[]{CoinZ.nameOf(sorted.get(i).getKey()), t});
        }
        return out;
    }

    private static int total(int[] v) {
        int t = 0;
        for (int x : v) t += x;
        return t;
    }

    // ── persistance JSON dossier monde ──────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_reputation.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : DATA.entrySet()) {
            int[] v = e.getValue();
            boolean any = false;
            for (int x : v) if (x > 0) { any = true; break; }
            if (!any) continue;
            JsonArray arr = new JsonArray();
            for (int x : v) arr.add(x);
            root.add(e.getKey().toString(), arr);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde réputation impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                JsonArray arr = e.getValue().getAsJsonArray();
                int[] v = new int[COUNT];
                for (int i = 0; i < COUNT && i < arr.size(); i++) v[i] = arr.get(i).getAsInt();
                DATA.put(UUID.fromString(e.getKey()), v);
            }
            Harbor.LOGGER.info("Harbor — réputation : {} joueur(s).", DATA.size());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement réputation impossible", ex);
        }
    }
}
