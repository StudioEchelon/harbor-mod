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

/** Stats des donjons : clears par type + par joueur. /donjons = le menu. */
public final class DungeonStats {

    private static final int[] CLEARS_BY_TYPE = new int[DungeonTypes.ALL.length];
    private static final Map<UUID, Integer> BY_PLAYER = new HashMap<>();
    private static final Map<UUID, String> NAMES = new HashMap<>();
    private static MinecraftServer server;

    private DungeonStats() {}

    public static void record(ServerPlayerEntity pl, int type) {
        CLEARS_BY_TYPE[Math.max(0, Math.min(type, CLEARS_BY_TYPE.length - 1))]++;
        BY_PLAYER.merge(pl.getUuid(), 1, Integer::sum);
        NAMES.put(pl.getUuid(), pl.getGameProfile().getName());
        save();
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
                    ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.DungeonDataPayload(
                            clears, names, tc, BY_PLAYER.getOrDefault(pl.getUuid(), 0)));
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
                pl.add(e.getKey().toString(), o);
            }
            root.add("players", pl);
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde stats donjons impossible", e);
        }
    }

    private static void load() {
        BY_PLAYER.clear();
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
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement stats donjons impossible", e);
        }
    }
}
