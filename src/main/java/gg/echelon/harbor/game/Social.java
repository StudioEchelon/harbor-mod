package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * SOCIAL & INFOS Essentials : /list (joueurs en ligne groupés par rang),
 * /whois &lt;joueur&gt;, /msgtoggle (accepter/refuser les MP), /ignore &amp;
 * /unignore (bloquer un joueur). L'ignore et le refus de MP sont persistés et
 * respectés par {@link Chat} (MP + chat public). Tout est accessible à tous.
 */
public final class Social {

    /** qui ignore qui : ignoreur → ensemble des ignorés. */
    private static final Map<UUID, Set<UUID>> IGNORED = new HashMap<>();
    /** joueurs qui refusent les MP. */
    private static final Set<UUID> MP_OFF = new HashSet<>();
    private static MinecraftServer server;

    private Social() {}

    /** vrai si {@code viewer} ignore {@code other} (messages masqués). */
    public static boolean ignores(UUID viewer, UUID other) {
        Set<UUID> s = IGNORED.get(viewer);
        return s != null && s.contains(other);
    }

    /** vrai si {@code target} refuse actuellement les MP. */
    public static boolean mpDisabled(UUID target) { return MP_OFF.contains(target); }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("list").executes(ctx -> list(ctx.getSource().getPlayer())));
            dispatcher.register(literal("whois").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> whois(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur")))));
            dispatcher.register(literal("msgtoggle").executes(ctx -> msgToggle(ctx.getSource().getPlayer())));
            dispatcher.register(literal("ignore").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> ignore(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur"), true))));
            dispatcher.register(literal("unignore").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> ignore(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur"), false))));
        });
    }

    private static int list(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        var players = server.getPlayerManager().getPlayerList();
        pl.sendMessage(Text.literal("⚓ ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal("À bord (" + players.size() + "/"
                        + server.getPlayerManager().getMaxPlayerCount() + ") :").setStyle(Chat.style(0xE8F5EC))), false);
        // groupés par rang, du plus haut au plus bas
        for (int idx = Ranks.RANKS.length - 1; idx >= 0; idx--) {
            Ranks.Rank r = Ranks.RANKS[idx];
            MutableText line = null;
            for (ServerPlayerEntity p : players) {
                if (Ranks.rankIdx(p.getUuid()) != idx) continue;
                if (line == null) {
                    line = Text.literal("  " + r.icon() + " ").setStyle(Chat.style(r.color()))
                            .append(Text.literal(r.name() + " : ").setStyle(Chat.style(r.color())));
                } else {
                    line.append(Text.literal("§7, "));
                }
                String tag = Essentials.isAfk(p.getUuid()) ? " §7(AFK)" : "";
                line.append(Text.literal(Nicks.display(p) + tag).setStyle(Chat.style(0xE8F5EC)));
            }
            if (line != null) pl.sendMessage(line, false);
        }
        return 1;
    }

    private static int whois(ServerPlayerEntity asker, String name) {
        if (asker == null) return 0;
        ServerPlayerEntity t = server.getPlayerManager().getPlayer(name);
        if (t == null) {
            asker.sendMessage(Text.literal("§cJoueur hors ligne ou introuvable : " + name), false);
            return 0;
        }
        Ranks.Rank r = Ranks.rank(t.getUuid());
        Clans.Clan clan = Clans.of(t.getUuid());
        long ticks = t.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME));
        long hours = ticks / 72000, mins = (ticks % 72000) / 1200;
        asker.sendMessage(Text.literal("🔎 ").setStyle(Chat.style(0x54C8E6))
                .append(Text.literal(t.getGameProfile().getName()).setStyle(Chat.style(0xE8F5EC))), false);
        asker.sendMessage(kv("Rang", r.icon() + " " + r.name(), r.color()), false);
        asker.sendMessage(kv("Clan", clan != null ? clan.name : "aucun", 0x5AE68C), false);
        asker.sendMessage(kv("Temps de jeu", hours + " h " + mins + " min", 0x8FD8FF), false);
        asker.sendMessage(kv("Ping", t.networkHandler.getLatency() + " ms", 0xFFD060), false);
        asker.sendMessage(kv("Monde", t.getServerWorld().getRegistryKey().getValue().toString(), 0x9AB0C8), false);
        return 1;
    }

    private static MutableText kv(String k, String v, int color) {
        return Text.literal("   " + k + " : §7").setStyle(Chat.style(0x9AB0C8))
                .append(Text.literal(v).setStyle(Chat.style(color)));
    }

    private static int msgToggle(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        boolean off;
        if (MP_OFF.remove(pl.getUuid())) off = false;
        else { MP_OFF.add(pl.getUuid()); off = true; }
        save();
        pl.sendMessage(Text.literal("✉ ").setStyle(Chat.style(0xC88AFF))
                .append(Text.literal(off ? "Tu ne reçois plus de MP." : "Tu reçois de nouveau les MP.")
                        .setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "✉", off ? "toast.harbor.mp.off" : "toast.harbor.mp.on", Notices.LILAC);
        return 1;
    }

    private static int ignore(ServerPlayerEntity pl, String name, boolean add) {
        if (pl == null) return 0;
        UUID id = server.getUserCache() != null
                ? server.getUserCache().findByName(name).map(p -> p.getId()).orElse(null) : null;
        if (id == null) {
            ServerPlayerEntity online = server.getPlayerManager().getPlayer(name);
            id = online != null ? online.getUuid() : null;
        }
        if (id == null) {
            pl.sendMessage(Text.literal("§cJoueur inconnu : " + name), false);
            return 0;
        }
        if (id.equals(pl.getUuid())) {
            pl.sendMessage(Text.literal("§7Tu ne peux pas t'ignorer toi-même."), false);
            return 0;
        }
        if (add) {
            IGNORED.computeIfAbsent(pl.getUuid(), k -> new LinkedHashSet<>()).add(id);
            pl.sendMessage(Text.literal("🚫 ").setStyle(Chat.style(0xE0645A))
                    .append(Text.literal("Tu ignores désormais " + name + ".").setStyle(Chat.style(0xE8F5EC))), false);
            Notices.toast(pl, "🚫", "toast.harbor.ignore.on", name, Notices.RED);
        } else {
            Set<UUID> s = IGNORED.get(pl.getUuid());
            if (s != null) s.remove(id);
            pl.sendMessage(Text.literal("✔ ").setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal("Tu n'ignores plus " + name + ".").setStyle(Chat.style(0xE8F5EC))), false);
            Notices.toast(pl, "✔", "toast.harbor.ignore.off", name, Notices.GREEN);
        }
        save();
        return 1;
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_social.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        JsonObject ign = new JsonObject();
        for (var e : IGNORED.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            JsonArray arr = new JsonArray();
            for (UUID u : e.getValue()) arr.add(u.toString());
            ign.add(e.getKey().toString(), arr);
        }
        root.add("ignored", ign);
        JsonArray off = new JsonArray();
        for (UUID u : MP_OFF) off.add(u.toString());
        root.add("mpOff", off);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde social impossible", ex);
        }
    }

    private static void load() {
        IGNORED.clear();
        MP_OFF.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.has("ignored")) {
                JsonObject ign = root.getAsJsonObject("ignored");
                for (String k : ign.keySet()) {
                    Set<UUID> s = new LinkedHashSet<>();
                    for (var el : ign.getAsJsonArray(k)) s.add(UUID.fromString(el.getAsString()));
                    IGNORED.put(UUID.fromString(k), s);
                }
            }
            if (root.has("mpOff")) {
                for (var el : root.getAsJsonArray("mpOff")) MP_OFF.add(UUID.fromString(el.getAsString()));
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement social impossible", ex);
        }
    }
}
