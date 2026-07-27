package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.WarpGoPayload;
import gg.echelon.harbor.network.WarpsDataPayload;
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

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * WARPS PUBLICS partagés par tout le serveur. /setwarp et /delwarp sont réservés
 * aux op (niveau 2) ; /warps liste et /warp &lt;nom&gt; téléporte tout le monde.
 * Chaque warp mémorise sa DIMENSION pour le cross-dimension ({@link Rafts#worldById}).
 * On ne réserve PAS les noms {@code spawn}/{@code donjons} : ceux-là restent gérés
 * par {@link Spawn} (branche literal prioritaire sur l'argument Brigadier).
 * Persistance JSON dans le dossier du monde.
 */
public final class Warps {

    private record Warp(String dim, double x, double y, double z, float yaw, float pitch) {}

    private static final Map<String, Warp> WARPS = new LinkedHashMap<>();
    private static MinecraftServer server;

    private Warps() {}

    /** Noms des warps publics + destinations réservées, pour l'autocomplétion. */
    public static java.util.List<String> getWarpNames() {
        java.util.List<String> names = new java.util.ArrayList<>(WARPS.keySet());
        names.add("spawn");
        names.add("donjons");
        return names;
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // réseau UI « carte marine »
        PayloadTypeRegistry.playS2C().register(WarpsDataPayload.ID, WarpsDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(WarpGoPayload.ID, WarpGoPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(WarpGoPayload.ID, (payload, ctx) -> {
            ServerPlayerEntity pl = ctx.player();
            // le serveur re-résout la destination — nom nettoyé, jamais confiance au client
            String name = sanitize(payload.name());
            if (name.isEmpty()) return;
            if (WARPS.containsKey(name)) {
                go(pl, name);
            } else if (name.equals("spawn") || name.equals("donjons")) {
                // destinations réservées gérées par Spawn : on repasse par la commande
                pl.getServer().getCommandManager().executeWithPrefix(pl.getCommandSource(), "warp " + name);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("setwarp").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WARP_MANAGE))
                    .then(argument("nom", StringArgumentType.word())
                            .executes(ctx -> setWarp(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            dispatcher.register(literal("delwarp").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.WARP_MANAGE))
                    .then(argument("nom", StringArgumentType.word())
                            .suggests(Suggest.WARPS)
                            .executes(ctx -> delWarp(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
            dispatcher.register(literal("warps").executes(ctx -> open(ctx.getSource().getPlayer())));
            // /warp <nom> : complète la commande /warp de Spawn (spawn/donjons restent prioritaires).
            dispatcher.register(literal("warp")
                    .then(argument("nom", StringArgumentType.word())
                            .suggests(Suggest.WARPS)
                            .executes(ctx -> go(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "nom")))));
        });
    }

    private static int setWarp(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        if (name.equals("spawn") || name.equals("donjons")) {
            pl.sendMessage(Text.literal("§cNom réservé (géré par /warp " + name + ")."), false);
            return 0;
        }
        WARPS.put(name, new Warp(pl.getServerWorld().getRegistryKey().getValue().toString(),
                pl.getX(), pl.getY(), pl.getZ(), pl.getYaw(), pl.getPitch()));
        save();
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Warp public « " + name + " » posé.").setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "⚓", "toast.harbor.warp.set", name, Notices.GOLD);
        return 1;
    }

    private static int delWarp(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        name = name.toLowerCase();
        if (WARPS.remove(name) == null) {
            pl.sendMessage(Text.literal("§cWarp « " + name + " » inconnu."), false);
            return 0;
        }
        save();
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Warp « " + name + " » supprimé.").setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "⚓", "toast.harbor.warp.del", name, Notices.GOLD);
        return 1;
    }

    /** garde un identifiant de warp propre (a-z0-9_), anti-injection côté serveur. */
    private static String sanitize(String s) {
        return s == null ? "" : s.toLowerCase().replaceAll("[^a-z0-9_]", "");
    }

    /** ouvre la carte marine côté client (spawn/donjons épinglés + warps publics). */
    private static int open(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        java.util.List<WarpsDataPayload.Entry> entries = new java.util.ArrayList<>();
        // destinations réservées, épinglées en tête de carte
        entries.add(new WarpsDataPayload.Entry("spawn", "spawn",
                Spawn.SPAWN_POS.getX(), Spawn.SPAWN_POS.getY(), Spawn.SPAWN_POS.getZ(), true, "Le ponton d'Harbor"));
        entries.add(new WarpsDataPayload.Entry("donjons", "donjons", 0, 0, 0, true, "Les portails réunis"));
        for (var e : WARPS.entrySet()) {
            Warp w = e.getValue();
            entries.add(new WarpsDataPayload.Entry(e.getKey(), w.dim(),
                    (int) Math.round(w.x()), (int) Math.round(w.y()), (int) Math.round(w.z()),
                    false, "Warp public"));
        }
        ServerPlayNetworking.send(pl, new WarpsDataPayload(entries));
        return 1;
    }

    private static int list(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        pl.sendMessage(Text.literal("⚓ Destinations :").setStyle(Chat.style(0x54C8E6)), false);
        pl.sendMessage(line("⚓ spawn", "Le ponton d'Harbor", "/warp spawn"), false);
        pl.sendMessage(line("☠ donjons", "Les portails réunis", "/warp donjons"), false);
        if (WARPS.isEmpty()) {
            pl.sendMessage(Text.literal("  §7Aucun warp public — les op en posent avec §f/setwarp <nom>§7.")
                    .setStyle(Chat.style(0x9AB0C8)), false);
            return 1;
        }
        for (String n : WARPS.keySet()) {
            pl.sendMessage(line("• " + n, "Warp public", "/warp " + n), false);
        }
        return 1;
    }

    private static MutableText line(String name, String desc, String cmd) {
        return Text.literal("  ▸ ").setStyle(Chat.style(0x445E66))
                .append(Text.literal(name).setStyle(Chat.style(0x5AE68C)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§7Cliquer pour y aller")))))
                .append(Text.literal(" — " + desc).setStyle(Chat.style(0x9AB0C8)));
    }

    private static int go(ServerPlayerEntity pl, String name) {
        if (pl == null) return 0;
        if (Cargo.blocksTeleport(pl)) return 0;   // cargo lourd : le retour se fait à la voile
        name = name.toLowerCase();
        Warp w = WARPS.get(name);
        if (w == null) {
            pl.sendMessage(Text.literal("§cWarp « " + name + " » inconnu — §f/warps§c pour la liste."), false);
            return 0;
        }
        ServerWorld world = Rafts.worldById(server, Identifier.of(w.dim()));
        if (world == null) {
            pl.sendMessage(Text.literal("§cLe monde de ce warp est introuvable."), false);
            return 0;
        }
        Teleports.recordBack(pl);
        pl.teleport(world, w.x(), w.y(), w.z(), w.yaw(), w.pitch());
        world.spawnParticles(net.minecraft.particle.ParticleTypes.REVERSE_PORTAL,
                w.x(), w.y() + 1, w.z(), 30, 0.4, 0.8, 0.4, 0.07);
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                SoundCategory.PLAYERS, 0.6f, 1.2f);
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal("En route vers « " + name + " ».").setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "⚓", "toast.harbor.warp.tp", name, Notices.TEAL);
        return 1;
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_warps.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : WARPS.entrySet()) {
            Warp w = e.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("dim", w.dim());
            o.addProperty("x", w.x());
            o.addProperty("y", w.y());
            o.addProperty("z", w.z());
            o.addProperty("yaw", w.yaw());
            o.addProperty("pitch", w.pitch());
            root.add(e.getKey(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde warps impossible", ex);
        }
    }

    private static void load() {
        WARPS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                WARPS.put(e.getKey(), new Warp(o.get("dim").getAsString(),
                        o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble(),
                        o.get("yaw").getAsFloat(), o.get("pitch").getAsFloat()));
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement warps impossible", ex);
        }
    }
}
