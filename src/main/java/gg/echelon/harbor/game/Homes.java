package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.HomeGoPayload;
import gg.echelon.harbor.network.HomesDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * DOMICILES multi-points (/sethome, /home, /homes, /delhome). Chaque domicile
 * mémorise sa DIMENSION : un home posé dans ton monde-radeau te ramène dans ton
 * monde-radeau, un home en haute mer te ramène en haute mer. Le nombre de homes
 * dépend du rang pirate ({@link Ranks}) : plus tu montes, plus tu en as.
 * Persistance JSON dans le dossier du monde. Confirmations en toast SDF.
 */
public final class Homes {

    /** un domicile : la dimension est stockée pour le cross-dimension. */
    private record Home(String dim, double x, double y, double z, float yaw, float pitch) {}

    private static final Map<UUID, Map<String, Home>> HOMES = new java.util.HashMap<>();

    /** Noms des domiciles d'un joueur donné, pour l'autocomplétion. */
    public static java.util.List<String> getHomeNames(UUID id) {
        Map<String, Home> mine = HOMES.get(id);
        return mine == null ? java.util.List.of() : new java.util.ArrayList<>(mine.keySet());
    }
    private static MinecraftServer server;

    private Homes() {}

    /** plafond de homes selon le rang : 1 (Moussaillon) → 8 (Légende des Mers). */
    public static int limit(UUID id) {
        return 1 + Ranks.rankIdx(id);
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // réseau UI « journal de bord / boussole »
        PayloadTypeRegistry.playS2C().register(HomesDataPayload.ID, HomesDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(HomeGoPayload.ID, HomeGoPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(HomeGoPayload.ID, (payload, ctx) -> {
            ServerPlayerEntity pl = ctx.player();
            // le serveur re-résout le domicile (le home doit appartenir au joueur)
            go(pl, payload.name());
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("sethome")
                    .executes(ctx -> set(ctx.getSource().getPlayer(), "maison"))
                    .then(argument("nom", StringArgumentType.word())
                            .executes(ctx -> set(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            dispatcher.register(literal("home")
                    .executes(ctx -> go(ctx.getSource().getPlayer(), null))
                    .then(argument("nom", StringArgumentType.word())
                            .suggests(Suggest.HOMES)
                            .executes(ctx -> go(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            dispatcher.register(literal("homes").executes(ctx -> open(ctx.getSource().getPlayer())));
            dispatcher.register(literal("delhome")
                    .executes(ctx -> del(ctx.getSource().getPlayer(), "maison"))
                    .then(argument("nom", StringArgumentType.word())
                            .suggests(Suggest.HOMES)
                            .executes(ctx -> del(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
        });
    }

    /** ouvre le « journal de bord » côté client : ancrages du joueur + plafond selon le rang. */
    private static int open(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        java.util.List<HomesDataPayload.Entry> entries = new java.util.ArrayList<>();
        Map<String, Home> mine = HOMES.get(pl.getUuid());
        if (mine != null) {
            for (var e : mine.entrySet()) {
                Home h = e.getValue();
                entries.add(new HomesDataPayload.Entry(e.getKey(), h.dim(),
                        (int) Math.round(h.x()), (int) Math.round(h.y()), (int) Math.round(h.z())));
            }
        }
        ServerPlayNetworking.send(pl, new HomesDataPayload(entries, limit(pl.getUuid())));
        return 1;
    }

    private static int set(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        Map<String, Home> mine = HOMES.computeIfAbsent(pl.getUuid(), k -> new LinkedHashMap<>());
        if (!mine.containsKey(name) && mine.size() >= limit(pl.getUuid())) {
            Notices.toast(pl, "⚑", "toast.harbor.home.full", String.valueOf(limit(pl.getUuid())), Notices.RED);
            pl.sendMessage(Text.literal("§cLimite de domiciles atteinte (" + limit(pl.getUuid())
                    + "). Monte en rang ou fais §f/delhome§c."), false);
            return 0;
        }
        mine.put(name, new Home(pl.getServerWorld().getRegistryKey().getValue().toString(),
                pl.getX(), pl.getY(), pl.getZ(), pl.getYaw(), pl.getPitch()));
        save();
        pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_CHAIN_PLACE,
                SoundCategory.PLAYERS, 0.7f, 1.3f);
        Notices.toast(pl, "⌂", "toast.harbor.home.set", name, Notices.GREEN);
        return 1;
    }

    private static int go(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        if (Cargo.blocksTeleport(pl)) return 0;   // cargo lourd : le retour se fait à la voile
        Map<String, Home> mine = HOMES.get(pl.getUuid());
        if (mine == null || mine.isEmpty()) {
            Notices.toast(pl, "⚑", "toast.harbor.home.none", Notices.RED);
            return 0;
        }
        if (name == null) name = mine.containsKey("maison") ? "maison" : mine.keySet().iterator().next();
        name = name.toLowerCase();
        Home h = mine.get(name);
        if (h == null) {
            Notices.toast(pl, "⚑", "toast.harbor.home.unknown", name, Notices.RED);
            return 0;
        }
        ServerWorld w = Rafts.worldById(server, Identifier.of(h.dim()));
        if (w == null) {
            Notices.toast(pl, "⚑", "toast.harbor.home.lostworld", Notices.RED);
            return 0;
        }
        Teleports.recordBack(pl);
        pl.teleport(w, h.x(), h.y(), h.z(), h.yaw(), h.pitch());
        w.spawnParticles(net.minecraft.particle.ParticleTypes.REVERSE_PORTAL,
                h.x(), h.y() + 1, h.z(), 24, 0.4, 0.7, 0.4, 0.06);
        w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                SoundCategory.PLAYERS, 0.6f, 1.2f);
        Notices.toast(pl, "⌂", "toast.harbor.home.tp", name, Notices.TEAL);
        return 1;
    }

    private static int list(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        Map<String, Home> mine = HOMES.get(pl.getUuid());
        if (mine == null || mine.isEmpty()) {
            pl.sendMessage(Text.literal("§7Aucun domicile — pose-en un avec §f/sethome [nom]§7."), false);
            return 0;
        }
        MutableText out = Text.literal("⌂ ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Tes domiciles (" + mine.size() + "/" + limit(pl.getUuid()) + ") : ")
                        .setStyle(Chat.style(0xE8F5EC)));
        boolean first = true;
        for (String n : mine.keySet()) {
            if (!first) out.append(Text.literal("§7, "));
            first = false;
            out.append(Text.literal(n).setStyle(Chat.style(0x8FD8FF)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/home " + n))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Text.literal("§7Aller à §f" + n)))));
        }
        pl.sendMessage(out, false);
        return 1;
    }

    private static int del(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        Map<String, Home> mine = HOMES.get(pl.getUuid());
        if (mine == null || mine.remove(name) == null) {
            Notices.toast(pl, "⚑", "toast.harbor.home.unknown", name, Notices.RED);
            return 0;
        }
        save();
        Notices.toast(pl, "⌂", "toast.harbor.home.del", name, Notices.GOLD);
        return 1;
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_homes.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : HOMES.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            JsonObject player = new JsonObject();
            for (var he : e.getValue().entrySet()) {
                Home h = he.getValue();
                JsonObject o = new JsonObject();
                o.addProperty("dim", h.dim());
                o.addProperty("x", h.x());
                o.addProperty("y", h.y());
                o.addProperty("z", h.z());
                o.addProperty("yaw", h.yaw());
                o.addProperty("pitch", h.pitch());
                player.add(he.getKey(), o);
            }
            root.add(e.getKey().toString(), player);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde domiciles impossible", ex);
        }
    }

    private static void load() {
        HOMES.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                Map<String, Home> mine = new LinkedHashMap<>();
                JsonObject player = e.getValue().getAsJsonObject();
                for (var he : player.entrySet()) {
                    JsonObject o = he.getValue().getAsJsonObject();
                    mine.put(he.getKey(), new Home(o.get("dim").getAsString(),
                            o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble(),
                            o.get("yaw").getAsFloat(), o.get("pitch").getAsFloat()));
                }
                HOMES.put(UUID.fromString(e.getKey()), mine);
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement domiciles impossible", ex);
        }
    }
}
