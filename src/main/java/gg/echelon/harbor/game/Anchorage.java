package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * PORT D'ATTACHE (/ancre) — le "/home" d'Harbor, à la sauce marine :
 * • /ancre poser : mémorise ta position (une seule ancre, gratuite) ;
 * • /ancre : retour à l'ancre après 5 s d'immobilité, 3 min de recharge ;
 * • /ancre lever : supprime l'ancre.
 * Persistance JSON dans le dossier du monde, tick gaté (aucun scan à vide).
 */
public final class Anchorage {

    private static final int WARMUP_TICKS = 100;      // 5 s
    private static final int COOLDOWN_TICKS = 3600;   // 3 min

    private record Anchor(double x, double y, double z, float yaw) {}

    private static final class Pending {
        long start;
        Vec3d from;
    }

    private static final Map<UUID, Anchor> ANCHORS = new HashMap<>();
    private static final Map<UUID, Long> COOLDOWN = new HashMap<>();
    private static final Map<UUID, Pending> PENDING = new HashMap<>();
    private static MinecraftServer server;

    private Anchorage() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        ServerTickEvents.END_SERVER_TICK.register(Anchorage::tick);

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("ancre")
                        .executes(ctx -> go(ctx.getSource().getPlayer()))
                        .then(literal("poser").executes(ctx -> set(ctx.getSource().getPlayer())))
                        .then(literal("lever").executes(ctx -> clear(ctx.getSource().getPlayer())))));
    }

    /** le joueur a-t-il une ancre posée ? (utilisé par le journal de bord) */
    public static boolean has(UUID id) { return ANCHORS.containsKey(id); }

    private static int set(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        ANCHORS.put(pl.getUuid(), new Anchor(pl.getX(), pl.getY(), pl.getZ(), pl.getYaw()));
        save();
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Port d'attache posé ici. ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("/ancre").setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal(" pour y revenir.").setStyle(Chat.style(0x9AB0C8))), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_CHAIN_PLACE,
                SoundCategory.PLAYERS, 0.8f, 0.9f);
        Logbook.trigger(pl, Logbook.Q_HOME);
        return 1;
    }

    private static int clear(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        if (ANCHORS.remove(pl.getUuid()) == null) {
            pl.sendMessage(Text.literal("✖ Tu n'as pas de port d'attache.").setStyle(Chat.style(0xE0645A)), false);
            return 0;
        }
        save();
        pl.sendMessage(Text.literal("⚓ Ancre levée.").setStyle(Chat.style(0x9AB0C8)), false);
        return 1;
    }

    private static int go(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        if (Cargo.blocksTeleport(pl)) return 0;   // cargo lourd : le retour se fait à la voile
        if (!ANCHORS.containsKey(pl.getUuid())) {
            pl.sendMessage(Text.literal("✖ Aucun port d'attache — fais ").setStyle(Chat.style(0xE0645A))
                    .append(Text.literal("/ancre poser").setStyle(Chat.style(0x8FD8FF))), false);
            return 0;
        }
        long now = pl.getServerWorld().getTime();
        long ready = COOLDOWN.getOrDefault(pl.getUuid(), 0L);
        if (now < ready) {
            pl.sendMessage(Text.literal("⌛ Ancre encore chaude — " + ((ready - now) / 20) + " s.")
                    .setStyle(Chat.style(0xF2B33D)), true);
            return 0;
        }
        Pending p = new Pending();
        p.start = now;
        p.from = pl.getPos();
        PENDING.put(pl.getUuid(), p);
        pl.sendMessage(Text.literal("⌛ Retour au port d'attache dans 5 s — ne bouge pas.")
                .setStyle(Chat.style(0x9AB0C8)), true);
        return 1;
    }

    private static void tick(MinecraftServer srv) {
        if (PENDING.isEmpty()) return;
        var it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(e.getKey());
            if (pl == null) { it.remove(); continue; }
            Pending p = e.getValue();
            if (pl.getPos().squaredDistanceTo(p.from) > 0.05) {
                pl.sendMessage(Text.literal("✖ Retour annulé (mouvement).").setStyle(Chat.style(0xE0645A)), true);
                it.remove();
                continue;
            }
            if (pl.getServerWorld().getTime() - p.start < WARMUP_TICKS) continue;
            it.remove();
            Anchor a = ANCHORS.get(pl.getUuid());
            if (a == null) continue;
            // l'ancre est posée sur le radeau du joueur → son monde privé.
            ServerWorld ocean = Rafts.raftWorld(srv, pl.getUuid());
            if (ocean == null) continue;
            pl.teleport(ocean, a.x(), a.y(), a.z(), a.yaw(), 0);
            COOLDOWN.put(pl.getUuid(), pl.getServerWorld().getTime() + COOLDOWN_TICKS);
            ocean.spawnParticles(ParticleTypes.REVERSE_PORTAL, a.x(), a.y() + 1, a.z(),
                    30, 0.4, 0.8, 0.4, 0.08);
            ocean.playSound(null, BlockPos.ofFloored(a.x(), a.y(), a.z()),
                    SoundEvents.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.6f, 1.1f);
        }
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_anchors.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : ANCHORS.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("x", e.getValue().x());
            o.addProperty("y", e.getValue().y());
            o.addProperty("z", e.getValue().z());
            o.addProperty("yaw", e.getValue().yaw());
            root.add(e.getKey().toString(), o);
        }
        try {
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde ancres impossible", ex);
        }
    }

    private static void load() {
        ANCHORS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                ANCHORS.put(UUID.fromString(e.getKey()), new Anchor(
                        o.get("x").getAsDouble(), o.get("y").getAsDouble(),
                        o.get("z").getAsDouble(), o.get("yaw").getAsFloat()));
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement ancres impossible", ex);
        }
    }
}
