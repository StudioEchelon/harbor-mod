package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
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

/**
 * FIRESTREAK — la série de connexions quotidiennes.
 *
 * <p>Un jour = une journée Harbor ({@link Quests#today()}, bascule à 5 h,
 * calculée sur le TEMPS RÉEL). Se connecter un jour J+1 après un jour J
 * prolonge la série ; sauter un jour la casse et repart à 1. La récompense
 * est versée UNE fois par journée, à la première connexion, avec titre à
 * l'écran + son + ligne de chat.</p>
 *
 * <h2>Barème</h2>
 * <ul>
 *   <li>Jours 1→7 : 150 / 200 / 250 / 300 / 400 / 500 / 750 Or, avec clés de
 *       caisse aux jours 3 et 7 et de l'XP de pass à partir du jour 5.</li>
 *   <li>Jour 8+ : {@code 750 + 25 × (jour − 7)} Or, plafonné à 1 500.</li>
 *   <li>Paliers 14 / 30 / 60 / 100 : gros bonus, et une PETITE dotation de
 *       CoinZ (50 / 100 / 200) — la seule de tout le système, la monnaie
 *       premium ne se farme pas.</li>
 * </ul>
 *
 * <p>Persistance : {@code harbor_firestreak.json}, SafeIO atomique, flush
 * coalescé 1×/min (pattern {@link Gold}).</p>
 */
public final class Firestreak {

    private Firestreak() {}

    private static final class Entry {
        int streak;         // série en cours
        int best;           // meilleure série atteinte
        long lastDay = Long.MIN_VALUE;   // dernière journée créditée
        int totalDays;      // jours de connexion cumulés
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            // léger différé : le joueur doit être en jeu pour voir le titre
            srv.execute(() -> srv.execute(() -> touch(pl)));
        });

        Perf.tick("firestreak", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            for (String name : new String[]{"serie", "streak", "firestreak"}) {
                dispatcher.register(literal(name).executes(c -> {
                    ServerPlayerEntity pl = c.getSource().getPlayer();
                    if (pl == null) return 0;
                    report(pl);
                    return 1;
                }));
            }
        });
    }

    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    // ── API ────────────────────────────────────────────────────────────

    public static int streak(UUID id) {
        Entry e = DATA.get(id);
        if (e == null) return 0;
        long today = Quests.today();
        // une série qui a sauté un jour est morte, même si rien n'a été touché
        return (e.lastDay == today || e.lastDay == today - 1) ? e.streak : 0;
    }

    public static int best(UUID id) { return DATA.getOrDefault(id, new Entry()).best; }

    public static int totalDays(UUID id) { return DATA.getOrDefault(id, new Entry()).totalDays; }

    // ── barème ─────────────────────────────────────────────────────────

    /** Or du jour {@code d} de la série (d ≥ 1). */
    public static int goldAt(int d) {
        return switch (d) {
            case 1 -> 150; case 2 -> 200; case 3 -> 250; case 4 -> 300;
            case 5 -> 400; case 6 -> 500; case 7 -> 750;
            default -> Math.min(1500, 750 + 25 * (d - 7));
        };
    }

    /** XP de pass de combat du jour {@code d}. */
    public static int xpAt(int d) {
        if (d >= 7) return 400 + Math.min(400, 10 * (d - 7));
        return switch (d) { case 5 -> 250; case 6 -> 300; default -> 0; };
    }

    /** clés de caisse du jour {@code d} (paliers compris). */
    public static int keysAt(int d) {
        return switch (d) {
            case 3 -> 1; case 7 -> 2; case 14 -> 3; case 30 -> 5; case 60 -> 8; case 100 -> 12;
            default -> (d > 7 && d % 7 == 0) ? 1 : 0;
        };
    }

    /** Or SUPPLÉMENTAIRE de palier (jours 14 / 30 / 60 / 100). */
    public static int milestoneGold(int d) {
        return switch (d) { case 14 -> 1000; case 30 -> 2500; case 60 -> 5000; case 100 -> 10000; default -> 0; };
    }

    /** CoinZ PREMIUM de palier — la seule dotation du système, volontairement rare. */
    public static int milestoneCoinz(int d) {
        return switch (d) { case 30 -> 50; case 60 -> 100; case 100 -> 200; default -> 0; };
    }

    /** un jour de palier ? (affichage doré + fanfare) */
    public static boolean isMilestone(int d) { return d == 7 || d == 14 || d == 30 || d == 60 || d == 100; }

    // ── crédit à la connexion ──────────────────────────────────────────

    /** enregistre la connexion du jour et verse la récompense s'il y a lieu. */
    public static synchronized void touch(ServerPlayerEntity pl) {
        if (pl == null || pl.isDisconnected()) return;
        long today = Quests.today();
        Entry e = DATA.computeIfAbsent(pl.getUuid(), k -> new Entry());
        if (e.lastDay == today) return;             // déjà compté aujourd'hui

        boolean broken = e.lastDay != Long.MIN_VALUE && e.lastDay < today - 1;
        int before = e.streak;
        e.streak = (e.lastDay == today - 1) ? e.streak + 1 : 1;
        e.lastDay = today;
        e.totalDays++;
        e.best = Math.max(e.best, e.streak);
        dirty = true;

        int d = e.streak;
        int gold = goldAt(d) + milestoneGold(d);
        int xp = xpAt(d);
        int keys = keysAt(d);
        int coinz = milestoneCoinz(d);

        if (gold > 0) Gold.add(pl.getUuid(), gold);
        if (xp > 0) BattlePass.addXp(pl, xp, "firestreak jour " + d);
        if (keys > 0) Crates.giveKey(pl, keys);
        if (coinz > 0) CoinZ.add(pl.getUuid(), coinz);

        boolean milestone = isMilestone(d);
        int accent = milestone ? 0xFFD060 : 0xFF7A3C;

        // ── titre plein écran ──
        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(6, 55, 14));
        pl.networkHandler.sendPacket(new TitleS2CPacket(
                Text.literal("🔥 SÉRIE " + d).setStyle(Chat.style(accent))));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal(broken && before > 1
                        ? "Série repartie de zéro — on remonte !"
                        : (milestone ? "PALIER ! " : "") + Gold.SYMBOL + " " + Gold.format(gold) + " Or"
                          + (keys > 0 ? "  ·  " + keys + " clé" + (keys > 1 ? "s" : "") : ""))
                        .setStyle(Chat.style(milestone ? 0xFFD060 : 0xE8F5EC))));

        // ── ligne de chat détaillée ──
        MutableText msg = Text.literal("🔥 ").setStyle(Chat.style(accent))
                .append(Text.literal("Firestreak — jour " + d + " ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(flames(d) + "  ").setStyle(Chat.style(accent)))
                .append(Text.literal(Gold.SYMBOL + " " + Gold.format(gold)).setStyle(Chat.style(Gold.COLOR)));
        if (xp > 0) msg.append(Text.literal("  🎟 " + xp + " XP").setStyle(Chat.style(0x8FD8FF)));
        if (keys > 0) msg.append(Text.literal("  📦 " + keys).setStyle(Chat.style(0xF2B33D)));
        if (coinz > 0) msg.append(Text.literal("  " + CoinZ.SYMBOL + " " + coinz).setStyle(Chat.style(0xC8A2FF)));
        pl.sendMessage(msg, false);
        if (broken && before > 1)
            pl.sendMessage(Text.literal("§7   Ta série de " + before
                    + " jours s'est cassée — reviens chaque jour avant 5 h du matin."), false);

        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                milestone ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.ENTITY_PLAYER_LEVELUP,
                SoundCategory.PLAYERS, 0.8f, milestone ? 1.0f : 1.3f);

        // un palier, ça se sait
        if (milestone && pl.getServer() != null) {
            Chat.broadcast(pl.getServer(), Text.literal("🔥 ").setStyle(Chat.style(0xFFD060))
                    .append(Text.literal("‹" + pl.getGameProfile().getName() + "›").setStyle(Chat.style(0x8FD8FF)))
                    .append(Text.literal(" tient une série de " + d + " jours d'affilée !")
                            .setStyle(Chat.style(0xE8F5EC))));
        }
    }

    // ── /serie ─────────────────────────────────────────────────────────

    private static void report(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        Entry e = DATA.computeIfAbsent(id, k -> new Entry());
        int cur = streak(id);
        int next = cur + 1;

        pl.sendMessage(Text.literal("§8§m                                                  "), false);
        pl.sendMessage(Text.literal("🔥 ").setStyle(Chat.style(0xFF7A3C))
                .append(Text.literal("FIRESTREAK").setStyle(Chat.style(0xFFD060))), false);
        pl.sendMessage(Text.literal("   Série en cours : ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(cur + " jour" + (cur > 1 ? "s" : "") + " " + flames(cur))
                        .setStyle(Chat.style(0xE8F5EC))), false);
        pl.sendMessage(Text.literal("   Record perso : ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(e.best + " jour" + (e.best > 1 ? "s" : ""))
                        .setStyle(Chat.style(0xE8F5EC))), false);
        pl.sendMessage(Text.literal("   Connexions cumulées : ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(String.valueOf(e.totalDays)).setStyle(Chat.style(0xE8F5EC))), false);

        boolean todayDone = e.lastDay == Quests.today();
        pl.sendMessage(Text.literal("   Demain (jour " + next + ") : ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(Gold.SYMBOL + " " + Gold.format(goldAt(next) + milestoneGold(next)))
                        .setStyle(Chat.style(Gold.COLOR)))
                .append(Text.literal(xpAt(next) > 0 ? "  🎟 " + xpAt(next) + " XP" : "")
                        .setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal(keysAt(next) > 0 ? "  📦 " + keysAt(next) : "")
                        .setStyle(Chat.style(0xF2B33D)))
                .append(Text.literal(milestoneCoinz(next) > 0 ? "  " + CoinZ.SYMBOL + " " + milestoneCoinz(next) : "")
                        .setStyle(Chat.style(0xC8A2FF))), false);
        pl.sendMessage(Text.literal(todayDone
                ? "   §7Récompense du jour déjà prise — reviens après 5 h du matin."
                : "   §7Ta récompense du jour t'attend : reconnecte-toi."), false);
        pl.sendMessage(Text.literal("§8§m                                                  "), false);
    }

    /** petite jauge de flammes sur 7 crans (cycle hebdomadaire). */
    private static String flames(int d) {
        int on = d <= 0 ? 0 : ((d - 1) % 7) + 1;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 7; i++) b.append(i < on ? '▰' : '▱');
        return b.toString();
    }

    // ── persistance ────────────────────────────────────────────────────

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_firestreak.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("s", e.streak);
            o.addProperty("b", e.best);
            o.addProperty("d", e.lastDay);
            o.addProperty("t", e.totalDays);
            root.add(en.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde firestreak impossible", e);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var en : root.entrySet()) {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.streak = o.get("s").getAsInt();
                e.best = o.get("b").getAsInt();
                e.lastDay = o.get("d").getAsLong();
                e.totalDays = o.has("t") ? o.get("t").getAsInt() : e.streak;
                DATA.put(UUID.fromString(en.getKey()), e);
            }
            Harbor.LOGGER.info("Harbor — Firestreak : {} série(s) chargée(s).", DATA.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement firestreak impossible", e);
        }
    }
}
