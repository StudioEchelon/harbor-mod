package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * SURNOMS cosmétiques (/nick, /realname). PUREMENT décoratif : c'est le nom
 * AFFICHÉ dans le chat/tab qui change, JAMAIS le vrai pseudo — les commandes
 * (/mp, /tpa…) et l'authentification continuent d'utiliser le pseudo réel, donc
 * aucune usurpation possible. Réservé aux rangs élevés (Second et +) ou aux op.
 * Les codes couleur « &amp; » sont autorisés. Persisté en JSON.
 */
public final class Nicks {

    /** rang minimum requis pour se donner un surnom (index dans {@link Ranks#RANKS}). */
    private static final int MIN_RANK = 4;   // Second

    private static final Map<UUID, String> NICKS = new HashMap<>();   // stocke déjà les § traduits
    private static MinecraftServer server;

    private Nicks() {}

    /** nom à AFFICHER pour ce joueur : surnom s'il en a un, sinon le vrai pseudo. */
    public static String display(ServerPlayerEntity pl) {
        String n = NICKS.get(pl.getUuid());
        return n != null ? n : pl.getGameProfile().getName();
    }

    private static boolean allowed(ServerPlayerEntity pl) {
        return pl.hasPermissionLevel(2) || Ranks.rankIdx(pl.getUuid()) >= MIN_RANK;
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("nick")
                    .then(literal("reset").executes(ctx -> reset(ctx.getSource().getPlayer())))
                    .then(argument("surnom", StringArgumentType.greedyString())
                            .executes(ctx -> set(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "surnom")))));
            dispatcher.register(literal("realname").then(argument("surnom", StringArgumentType.word())
                    .executes(ctx -> realname(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "surnom")))));
        });
    }

    private static int set(ServerPlayerEntity pl, String raw) {
        if (pl == null) return 0;
        if (!allowed(pl)) {
            pl.sendMessage(Text.literal("§cLes surnoms sont réservés au rang Second et au-dessus."), false);
            return 0;
        }
        String nick = raw.replace('&', '§');
        // borne de longueur (hors codes couleur) pour éviter les débordements de chat
        if (nick.replaceAll("§.", "").length() > 20) {
            pl.sendMessage(Text.literal("§cSurnom trop long (20 caractères max)."), false);
            return 0;
        }
        NICKS.put(pl.getUuid(), nick);
        save();
        pl.sendMessage(Text.literal("🏷 ").setStyle(Chat.style(0xC88AFF))
                .append(Text.literal("Surnom posé : ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(nick)), false);
        Notices.toast(pl, "🏷", "toast.harbor.nick.set", nick.replaceAll("§.", ""), Notices.LILAC);
        return 1;
    }

    private static int reset(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        NICKS.remove(pl.getUuid());
        save();
        pl.sendMessage(Text.literal("🏷 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Surnom retiré — retour au vrai pseudo.").setStyle(Chat.style(0xE8F5EC))), false);
        Notices.toast(pl, "🏷", "toast.harbor.nick.reset", Notices.GOLD);
        return 1;
    }

    private static int realname(ServerPlayerEntity asker, String nick) {
        if (asker == null) return 0;
        String plain = nick.toLowerCase();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            String disp = display(p).replaceAll("§.", "").toLowerCase();
            if (disp.equals(plain)) {
                asker.sendMessage(Text.literal("🔎 ").setStyle(Chat.style(0x54C8E6))
                        .append(Text.literal(nick + " = " + p.getGameProfile().getName())
                                .setStyle(Chat.style(0xE8F5EC))), false);
                return 1;
            }
        }
        asker.sendMessage(Text.literal("§7Aucun joueur en ligne sous ce surnom."), false);
        return 0;
    }

    // ── persistance ────────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_nicks.json"); }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : NICKS.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde surnoms impossible", ex);
        }
    }

    private static void load() {
        NICKS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String k : root.keySet()) NICKS.put(UUID.fromString(k), root.get(k).getAsString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement surnoms impossible", ex);
        }
    }
}
