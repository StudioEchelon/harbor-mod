package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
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

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * ECHELONIUM — LE minerai de prestige : chaque bloc miné = +1 point au
 * CLASSEMENT (façon Trixium). Se trouve dans les donjons, les cœurs d'îles
 * et les épaves. /echelonium ouvre le classement.
 */
public final class Echelonium {

    private static final Map<UUID, Integer> POINTS = new HashMap<>();
    private static final Map<UUID, String> NAMES = new HashMap<>();
    private static MinecraftServer server;

    /** une modification attend d'être écrite (flush périodique, cf. init()). */
    private static boolean dirty;

    private Echelonium() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // PERF : save() était appelé DANS le handler de bloc cassé — une réécriture
        // complète du fichier par minerai miné, sur le thread serveur. On coalesce :
        // au plus 1 écriture toutes les 5 min (perte max = 5 min de points).
        Perf.tick("echelonium", srv -> {
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!state.isOf(gg.echelon.harbor.HarborBlocks.ECHELONIUM_ORE)) return;
            if (!(player instanceof ServerPlayerEntity spl)) return;
            int total = POINTS.merge(spl.getUuid(), 1, Integer::sum);
            NAMES.put(spl.getUuid(), spl.getGameProfile().getName());
            spl.sendMessage(Text.literal("§a✦ +1 Echelonium §7— total : §f" + total
                    + " §7(rang #" + rankOf(spl.getUuid()) + ")"), true);
            world.playSound(null, pos, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME,
                    SoundCategory.BLOCKS, 1f, 1.4f);
            if (total % 50 == 0) {
                srvBroadcast("§a✦ " + spl.getGameProfile().getName()
                        + " §fatteint §a" + total + " Echelonium §f!");
            }
            dirty = true;
        });

        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("echelonium").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl != null) sendData(pl);
                    return 1;
                })));
    }

    private static void srvBroadcast(String msg) {
        if (server != null) server.getPlayerManager().broadcast(Text.literal(msg), false);
    }

    public static int rankOf(UUID id) {
        int mine = POINTS.getOrDefault(id, 0);
        int rank = 1;
        for (int v : POINTS.values()) if (v > mine) rank++;
        return rank;
    }

    /** crédite des points de classement (utilisé par le prestige : {@link Prestige}). */
    public static void addPoints(UUID id, String name, int n) {
        if (id == null || n <= 0) return;
        POINTS.merge(id, n, Integer::sum);
        if (name != null && !name.isEmpty()) NAMES.put(id, name);
        dirty = true;
    }

    /** classement décroissant (name, points) — agrégé par {@link Leaderboards}. */
    public static List<Object[]> topList(int limit) {
        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(POINTS.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
            if (sorted.get(i).getValue() <= 0) break;
            out.add(new Object[]{NAMES.getOrDefault(sorted.get(i).getKey(), "?"), sorted.get(i).getValue()});
        }
        return out;
    }

    public static void sendData(ServerPlayerEntity pl) {
        List<Map.Entry<UUID, Integer>> sorted = new ArrayList<>(POINTS.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        List<String> names = new ArrayList<>();
        List<Integer> pts = new ArrayList<>();
        for (int i = 0; i < Math.min(10, sorted.size()); i++) {
            names.add(NAMES.getOrDefault(sorted.get(i).getKey(), "?"));
            pts.add(sorted.get(i).getValue());
        }
        ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.EcheloniumDataPayload(
                names, pts, POINTS.getOrDefault(pl.getUuid(), 0), rankOf(pl.getUuid())));
    }

    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_echelonium.json"); }

    private static void save() {
        if (server == null) return;
        try {
            JsonObject root = new JsonObject();
            for (var e : POINTS.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("p", e.getValue());
                o.addProperty("n", NAMES.getOrDefault(e.getKey(), "?"));
                root.add(e.getKey().toString(), o);
            }
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde echelonium impossible", e);
        }
    }

    private static void load() {
        POINTS.clear();
        NAMES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) {
                UUID id = UUID.fromString(k);
                JsonObject o = root.getAsJsonObject(k);
                POINTS.put(id, o.get("p").getAsInt());
                NAMES.put(id, o.get("n").getAsString());
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement echelonium impossible", e);
        }
    }
}
