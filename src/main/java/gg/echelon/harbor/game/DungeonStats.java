package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/** Stats des donjons : clears par type + par joueur. /donjons = le menu. */
public final class DungeonStats {

    private static final int[] CLEARS_BY_TYPE = new int[DungeonTypes.ALL.length];
    private static final Map<UUID, Integer> BY_PLAYER = new HashMap<>();
    /** clears de CE joueur, type par type — alimente l'écran /donjons (état de
     *  chaque donjon + progression « n / 10 » du succès « Les dix ont cédé »).
     *  Achievements porte déjà un bitmask équivalent mais ne l'expose pas. */
    private static final Map<UUID, int[]> BY_PLAYER_TYPE = new HashMap<>();
    private static final Map<UUID, String> NAMES = new HashMap<>();
    private static MinecraftServer server;

    private DungeonStats() {}

    public static void record(ServerPlayerEntity pl, int type) {
        int t = Math.max(0, Math.min(type, CLEARS_BY_TYPE.length - 1));
        CLEARS_BY_TYPE[t]++;
        BY_PLAYER.merge(pl.getUuid(), 1, Integer::sum);
        BY_PLAYER_TYPE.computeIfAbsent(pl.getUuid(), k -> new int[CLEARS_BY_TYPE.length])[t]++;
        NAMES.put(pl.getUuid(), pl.getGameProfile().getName());
        Achievements.onDungeonCleared(pl, type);
        save();
    }

    /** nombre total de donjons nettoyés par ce joueur — accès externe (Achievements). */
    public static int clears(UUID id) { return BY_PLAYER.getOrDefault(id, 0); }

    /** clears de ce joueur type par type (jamais null, toujours de la bonne taille). */
    public static int[] clearsByType(UUID id) {
        int[] a = BY_PLAYER_TYPE.get(id);
        return a == null ? new int[CLEARS_BY_TYPE.length] : a;
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("donjons").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl == null) return 0;
                    List<Integer> clears = new ArrayList<>();
                    for (int c : CLEARS_BY_TYPE) clears.add(c);
                    List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(BY_PLAYER.entrySet());
                    sorted.sort((a, b) -> b.getValue() - a.getValue());
                    List<String> names = new ArrayList<>();
                    List<Integer> tc = new ArrayList<>();
                    for (int i = 0; i < Math.min(5, sorted.size()); i++) {
                        names.add(NAMES.getOrDefault(sorted.get(i).getKey(), "?"));
                        tc.add(sorted.get(i).getValue());
                    }
                    List<Integer> mine = new ArrayList<>();
                    for (int c : clearsByType(pl.getUuid())) mine.add(c);
                    ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.DungeonDataPayload(
                            clears, names, tc, BY_PLAYER.getOrDefault(pl.getUuid(), 0),
                            mine, Dungeons.activeType(pl),
                            gg.echelon.harbor.game.perms.Perms.has(
                                    pl, gg.echelon.harbor.game.perms.PermNodes.PORTAL)));
                    return 1;
                })));
    }

    /** classement décroissant (name, clears) — agrégé par {@link Leaderboards}. */
    public static List<Object[]> topList(int limit) {
        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(BY_PLAYER.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
            if (sorted.get(i).getValue() <= 0) break;
            out.add(new Object[]{NAMES.getOrDefault(sorted.get(i).getKey(), "?"), sorted.get(i).getValue()});
        }
        return out;
    }

    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_dungeonstats.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            JsonObject types = new JsonObject();
            for (int i = 0; i < CLEARS_BY_TYPE.length; i++) types.addProperty(String.valueOf(i), CLEARS_BY_TYPE[i]);
            root.add("types", types);
            JsonObject pl = new JsonObject();
            for (var e : BY_PLAYER.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("c", e.getValue());
                o.addProperty("n", NAMES.getOrDefault(e.getKey(), "?"));
                int[] byType = BY_PLAYER_TYPE.get(e.getKey());
                if (byType != null) {
                    com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                    for (int c : byType) arr.add(c);
                    o.add("t", arr);
                }
                pl.add(e.getKey().toString(), o);
            }
            root.add("players", pl);
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde stats donjons impossible", e);
        }
    }

    private static void load() {
        BY_PLAYER.clear();
        BY_PLAYER_TYPE.clear();
        NAMES.clear();
        java.util.Arrays.fill(CLEARS_BY_TYPE, 0);
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject types = root.getAsJsonObject("types");
            for (String k : types.keySet()) {
                int i = Integer.parseInt(k);
                if (i < CLEARS_BY_TYPE.length) CLEARS_BY_TYPE[i] = types.get(k).getAsInt();
            }
            JsonObject pl = root.getAsJsonObject("players");
            for (String k : pl.keySet()) {
                UUID id = UUID.fromString(k);
                JsonObject o = pl.getAsJsonObject(k);
                BY_PLAYER.put(id, o.get("c").getAsInt());
                NAMES.put(id, o.get("n").getAsString());
                // « t » absent = sauvegarde d'avant le suivi par type : on repart
                // à zéro pour ce joueur, le total « c » reste juste.
                if (o.has("t")) {
                    com.google.gson.JsonArray arr = o.getAsJsonArray("t");
                    int[] byType = new int[CLEARS_BY_TYPE.length];
                    for (int i = 0; i < Math.min(arr.size(), byType.length); i++)
                        byType[i] = arr.get(i).getAsInt();
                    BY_PLAYER_TYPE.put(id, byType);
                }
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement stats donjons impossible", e);
        }
    }
}
