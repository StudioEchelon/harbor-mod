package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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
 * <h2>Barème — CYCLE DE 9 JOURS</h2>
 * <ul>
 *   <li>Or : 150 / 200 / 300 / 400 / 550 / 700 / 900 / 1200 / <b>2000</b>.</li>
 *   <li>Clés de caisse : jour 3 (1), jour 7 (2), jour 9 (3).</li>
 *   <li>XP de pass : à partir du jour 5 (250 / 300 / 400 / 500 / 800).</li>
 *   <li>Jour 9 = sommet du cycle : 2 000 Or + 3 clés + 800 XP + 50 CoinZ.</li>
 * </ul>
 *
 * <h2>CHOIX : au jour 10, le cycle REBOUCLE au jour 1</h2>
 * <p>La série ABSOLUE continue de monter (record, cumul, annonce serveur), mais
 * la récompense est indexée sur le jour DANS LE CYCLE ({@link #cycleDay(int)}).
 * Motif : (a) la barre du HUD garde un sens — elle se remplit toujours sur 9,
 * (b) ça évite l'inflation infinie d'un « jour 400 » qui casserait l'économie,
 * (c) répéter éternellement le jour 9 (2 000 Or/jour) reviendrait à distribuer
 * plus que la voteparty pour une simple connexion. Le mérite du long terme est
 * récompensé à part, par les BONUS D'ENDURANCE ci-dessous.</p>
 *
 * <p>Bonus d'endurance, sur la série ABSOLUE (hors cycle) : jours 30 / 60 / 100
 * → Or supplémentaire et une PETITE dotation de CoinZ — la monnaie premium ne
 * se farme pas.</p>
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
            srv.execute(() -> srv.execute(() -> {
                touch(pl);
                // pushState INCONDITIONNEL : touch() sort tôt si la journée est
                // déjà encaissée, mais le HUD a besoin de l'état dans tous les cas.
                pushState(pl, false);
            }));
        });

        Perf.tick("firestreak", srv -> {
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            for (String name : new String[]{"serie", "streak", "firestreak"}) {
                dispatcher.register(literal(name).executes(c -> {
                    ServerPlayerEntity pl = c.getSource().getPlayer();
                    if (pl == null) return 0;
                    openScreen(pl);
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

    /** longueur du cycle de récompenses. */
    public static final int CYCLE = 9;

    /**
     * Jour DANS LE CYCLE (1..9) pour une série absolue {@code d}.
     * Jour 10 → 1, jour 18 → 9, jour 19 → 1 : le cycle reboucle (cf. en-tête).
     */
    public static int cycleDay(int d) {
        return d <= 0 ? 0 : ((d - 1) % CYCLE) + 1;
    }

    /** Or du jour {@code d} de la série (d ≥ 1), bonus d'endurance exclu. */
    public static int goldAt(int d) {
        return switch (cycleDay(d)) {
            case 1 -> 150; case 2 -> 200; case 3 -> 300;
            case 4 -> 400; case 5 -> 550; case 6 -> 700;
            case 7 -> 900; case 8 -> 1200; case 9 -> 2000;
            default -> 0;
        };
    }

    /** XP de pass de combat du jour {@code d}. */
    public static int xpAt(int d) {
        return switch (cycleDay(d)) {
            case 5 -> 250; case 6 -> 300; case 7 -> 400; case 8 -> 500; case 9 -> 800;
            default -> 0;
        };
    }

    /** clés de caisse du jour {@code d}. */
    public static int keysAt(int d) {
        return switch (cycleDay(d)) {
            case 3 -> 1; case 7 -> 2; case 9 -> 3;
            default -> 0;
        };
    }

    /** CoinZ du jour {@code d} — uniquement le sommet du cycle (jour 9). */
    public static int coinzAt(int d) {
        return cycleDay(d) == 9 ? 50 : 0;
    }

    /**
     * Or SUPPLÉMENTAIRE d'ENDURANCE — indexé sur la série ABSOLUE, pas sur le
     * cycle : c'est ce qui récompense la durée maintenant que le cycle reboucle.
     */
    public static int milestoneGold(int d) {
        return switch (d) { case 30 -> 2500; case 60 -> 5000; case 100 -> 10000; default -> 0; };
    }

    /** CoinZ d'endurance — volontairement rare, la monnaie premium ne se farme pas. */
    public static int milestoneCoinz(int d) {
        return switch (d) { case 30 -> 100; case 60 -> 200; case 100 -> 400; default -> 0; };
    }

    /** un jour remarquable ? (affichage doré + fanfare) : sommet de cycle ou endurance. */
    public static boolean isMilestone(int d) {
        return cycleDay(d) == 9 || d == 30 || d == 60 || d == 100;
    }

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
        int coinz = coinzAt(d) + milestoneCoinz(d);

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
        Notify.info(pl, msg);
        if (broken && before > 1)
            Notify.info(pl, Text.literal("§7   Ta série de " + before
                    + " jours s'est cassée — reviens chaque jour avant 5 h du matin."));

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

    // ── écran /firestreak (payload) ────────────────────────────────────

    /** ouvre l'écran des récompenses côté client. */
    public static void openScreen(ServerPlayerEntity pl) { pushState(pl, true); }

    /** pousse l'état sans forcer l'ouverture (alimente le HUD à la connexion). */
    public static void pushState(ServerPlayerEntity pl, boolean open) {
        if (pl == null || pl.isDisconnected()) return;
        UUID id = pl.getUuid();
        Entry e = DATA.get(id);
        int cur = streak(id);

        // le barème est calculé SERVEUR, palier par palier : le client n'a
        // aucune table en dur et ne peut pas mentir sur ce qu'il va toucher.
        List<gg.echelon.harbor.network.FirestreakDataPayload.Day> rows = new ArrayList<>(CYCLE);
        for (int d = 1; d <= CYCLE; d++)
            rows.add(new gg.echelon.harbor.network.FirestreakDataPayload.Day(
                    d, goldAt(d), xpAt(d), keysAt(d), coinzAt(d)));

        ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.FirestreakDataPayload(
                cur,
                e == null ? 0 : e.best,
                e == null ? 0 : e.totalDays,
                cycleDay(cur),
                e != null && e.lastDay == Quests.today(),
                Quests.msUntilReset(),
                open,
                rows));
    }

    /** petite jauge de flammes sur les {@link #CYCLE} crans du cycle. */
    private static String flames(int d) {
        int on = cycleDay(d);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < CYCLE; i++) b.append(i < on ? '▰' : '▱');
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
                try {
                    JsonObject o = en.getValue().getAsJsonObject();
                    Entry e = new Entry();
                    e.streak = o.get("s").getAsInt();
                    e.best = o.get("b").getAsInt();
                    e.lastDay = o.get("d").getAsLong();
                    e.totalDays = o.has("t") ? o.get("t").getAsInt() : e.streak;
                    DATA.put(UUID.fromString(en.getKey()), e);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — Firestreak : entrée illisible ignorée ({}) : {}",
                            en.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — Firestreak : {} série(s) chargée(s).", DATA.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement firestreak impossible", e);
        }
    }
}
