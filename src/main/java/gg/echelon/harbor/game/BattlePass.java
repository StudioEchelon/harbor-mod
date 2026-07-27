package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.network.BattlePassActionPayload;
import gg.echelon.harbor.network.BattlePassUiPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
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
 * BATTLEPASS Harbor — 3 rangées (GRATUITE / OR / DIAMANT), paliers à
 * récompenses, progression d'XP de pass gagnée EN JOUANT (objectifs du journal,
 * récompense quotidienne, kraken, temps de jeu — branché sur {@link Logbook},
 * PAS de scan par tick). OR et DIAMANT s'achètent en {@link CoinZ}.
 *
 * <p>Autorité 100 % serveur : achat de rangée et réclamation de palier
 * revalidés ici. Récompenses réclamées PERSISTÉES par saison (pas de double
 * réclamation). Sync à l'ouverture et sur changement, jamais par tick.
 */
public final class BattlePass {

    // ── saison ──────────────────────────────────────────────────────────
    public static final int SEASON = 1;
    /** fin de saison (constante) : ~30 septembre 2026. Réinitialisation à la bascule. */
    public static final long SEASON_END_MS = 1790726400000L;

    // ── barème ──────────────────────────────────────────────────────────
    public static final int TIER_COUNT = 10;
    public static final int XP_PER_TIER = 1000;

    // ── prix des rangées payantes (CoinZ) ───────────────────────────────
    public static final int GOLD_PRICE = 500;
    public static final int DIAMOND_PRICE = 1200;

    private BattlePass() {}

    // ── récompenses ──────────────────────────────────────────────────────
    private enum Kind { COINZ, KEY, ITEM, GRADE }

    private record Reward(Kind kind, ItemStack icon, int amount, String label, String extra) {}

    private static Reward coinz(int n) {
        return new Reward(Kind.COINZ, new ItemStack(Items.GOLD_INGOT), n, CoinZ.format(n) + " CoinZ", null);
    }
    private static Reward keys(int n) {
        return new Reward(Kind.KEY, new ItemStack(HarborBlocks.CRATE_KEY), n,
                n + " clé" + (n > 1 ? "s" : ""), null);
    }
    private static Reward item(net.minecraft.item.Item it, int n, String label) {
        return new Reward(Kind.ITEM, new ItemStack(it, n), n, label, null);
    }
    /** grade temporaire (haut palier diamant). extra = "grade|durée" (cf. /perm settemp). */
    private static Reward grade(String label, String gradeAndDur) {
        return new Reward(Kind.GRADE, new ItemStack(Items.NETHER_STAR), 1, label, gradeAndDur);
    }

    /** REWARDS[row][tier] — row 0 gratuite, 1 or, 2 diamant. Longueur = TIER_COUNT. */
    private static final Reward[][] REWARDS = new Reward[3][TIER_COUNT];
    static {
        // ── rangée GRATUITE : petites récompenses, ouverte à tous ──
        REWARDS[0][0] = coinz(50);
        REWARDS[0][1] = item(HarborBlocks.RUM_BOTTLE, 3, "3 rhums");
        REWARDS[0][2] = coinz(75);
        REWARDS[0][3] = keys(1);
        REWARDS[0][4] = item(HarborBlocks.BANANA, 8, "8 bananes");
        REWARDS[0][5] = coinz(100);
        REWARDS[0][6] = item(HarborBlocks.FISHING_NET_ITEM, 2, "2 filets");
        REWARDS[0][7] = keys(1);
        REWARDS[0][8] = coinz(150);
        REWARDS[0][9] = keys(2);
        // ── rangée OR : payante, plus généreuse ──
        REWARDS[1][0] = coinz(100);
        REWARDS[1][1] = keys(1);
        REWARDS[1][2] = item(HarborBlocks.ZIRCON_INGOT, 4, "4 zircons");
        REWARDS[1][3] = item(HarborBlocks.TREASURE_MAP, 1, "Carte au trésor");
        REWARDS[1][4] = coinz(200);
        REWARDS[1][5] = keys(2);
        REWARDS[1][6] = item(HarborBlocks.HARPOON, 1, "Harpon");
        REWARDS[1][7] = coinz(250);
        REWARDS[1][8] = item(HarborBlocks.PIRATE_PISTOL, 1, "Pistolet pirate");
        REWARDS[1][9] = item(HarborBlocks.GOLDEN_TREASURE, 1, "Trésor doré");
        // ── rangée DIAMANT : payante, prestige ──
        REWARDS[2][0] = keys(1);
        REWARDS[2][1] = coinz(200);
        REWARDS[2][2] = item(HarborBlocks.HARPOON_GUN, 1, "Fusil-harpon");
        REWARDS[2][3] = keys(3);
        REWARDS[2][4] = item(HarborBlocks.TROMBLON, 1, "Tromblon");
        REWARDS[2][5] = coinz(400);
        REWARDS[2][6] = item(HarborBlocks.ZIRCON_CHESTPLATE, 1, "Plastron zircon");
        REWARDS[2][7] = item(HarborBlocks.CANNON_ITEM, 1, "Canon");
        REWARDS[2][8] = coinz(600);
        REWARDS[2][9] = grade("Grade Corsaire (7j)", "corsaire|7d");
    }

    // ── état joueur ──────────────────────────────────────────────────────
    private static final class Entry {
        long xp;
        boolean gold, diamond;
        long[] claimed = new long[3];   // bitmask des paliers réclamés par rangée
        int season = SEASON;

        boolean isClaimed(int row, int tier) { return (claimed[row] & (1L << tier)) != 0; }
        void setClaimed(int row, int tier) { claimed[row] |= 1L << tier; }
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static MinecraftServer server;
    /** une modification attend d'être écrite (flush périodique, cf. init()). */
    private static boolean dirty;

    public static void init() {
        PayloadTypeRegistry.playS2C().register(BattlePassUiPayload.ID, BattlePassUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(BattlePassActionPayload.ID, BattlePassActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(BattlePassActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() ->
                        handle(ctx.player(), payload.op(), payload.row(), payload.tier())));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // PERF : addXp() écrivait TOUT le fichier à chaque appel. Logbook crédite
        // 20 XP « temps de jeu » à CHAQUE joueur toutes les 60 s (Logbook:143) →
        // N réécritures complètes dans un même tick, d'un fichier qui contient une
        // entrée par joueur ayant jamais joué. Coût O(joueurs²)/min. On coalesce.
        Perf.tick("passe", srv -> {
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("battlepass").executes(ctx -> open(ctx.getSource().getPlayer())));
            dispatcher.register(literal("bp").executes(ctx -> open(ctx.getSource().getPlayer())));
        });
    }

    private static Entry get(UUID id) {
        Entry e = DATA.computeIfAbsent(id, k -> new Entry());
        if (e.season != SEASON) {   // nouvelle saison → reset
            e.xp = 0; e.gold = false; e.diamond = false;
            e.claimed = new long[3]; e.season = SEASON;
        }
        return e;
    }

    // ── XP de pass (event-driven, appelé par Logbook & co) ───────────────
    /** ajoute de l'XP de pass ; annonce la montée de palier. Persiste. */
    public static void addXp(ServerPlayerEntity pl, int n, String reason) {
        if (pl == null || n <= 0) return;
        Entry e = get(pl.getUuid());
        int before = tierOf(e.xp);
        e.xp += n;
        int after = tierOf(e.xp);
        dirty = true;
        if (after > before) {
            pl.sendMessage(Text.literal("🎟 ").setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal("Battlepass — palier " + after + " atteint ! ")
                            .setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal("§7/battlepass")), false);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.5f);
        }
        // rafraîchit l'écran s'il est ouvert (le client le redemande aussi périodiquement)
        sendUi(pl, false);
    }

    private static int tierOf(long xp) {
        return (int) Math.min(TIER_COUNT, xp / XP_PER_TIER);
    }

    // ── réseau écran ──────────────────────────────────────────────────────
    private static int open(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        sendUi(pl, true);
        return 1;
    }

    private static void handle(ServerPlayerEntity pl, byte op, byte row, byte tier) {
        if (pl == null) return;
        switch (op) {
            case 0 -> { sendUi(pl, false); return; }
            case 1 -> buyRow(pl, 1);
            case 2 -> buyRow(pl, 2);
            case 3 -> claim(pl, row, tier);
            default -> { return; }
        }
        sendUi(pl, false);
    }

    private static void buyRow(ServerPlayerEntity pl, int row) {
        Entry e = get(pl.getUuid());
        boolean owned = row == 1 ? e.gold : e.diamond;
        if (owned) { deny(pl, "Rangée déjà débloquée."); return; }
        int price = row == 1 ? GOLD_PRICE : DIAMOND_PRICE;
        if (!CoinZ.trySpend(pl.getUuid(), price)) {
            deny(pl, "Solde CoinZ insuffisant (" + CoinZ.format(price) + " requis).");
            return;
        }
        if (row == 1) e.gold = true; else e.diamond = true;
        save();
        pl.sendMessage(Text.literal("🎟 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Rangée " + (row == 1 ? "OR" : "DIAMANT")
                        + " débloquée ! Réclame tes paliers atteints.").setStyle(Chat.style(0xE8F5EC))), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_REWARD, SoundCategory.PLAYERS, 0.8f, 1.1f);
    }

    private static void claim(ServerPlayerEntity pl, int row, int tier) {
        if (row < 0 || row > 2 || tier < 0 || tier >= TIER_COUNT) return;
        Entry e = get(pl.getUuid());
        // rangée possédée ?
        boolean owned = row == 0 || (row == 1 ? e.gold : e.diamond);
        if (!owned) { deny(pl, "Débloque d'abord cette rangée."); return; }
        // palier atteint ?
        if (tierOf(e.xp) <= tier) { deny(pl, "Palier pas encore atteint."); return; }
        if (e.isClaimed(row, tier)) { deny(pl, "Déjà réclamé."); return; }
        Reward r = REWARDS[row][tier];
        if (r == null) { e.setClaimed(row, tier); save(); return; }
        grant(pl, r);
        e.setClaimed(row, tier);
        save();
        pl.sendMessage(Text.literal("🎁 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Récompense réclamée : ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(r.label()).setStyle(Chat.style(0x5AE68C))), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_REWARD, SoundCategory.PLAYERS, 0.9f, 1.3f);
    }

    private static void grant(ServerPlayerEntity pl, Reward r) {
        switch (r.kind()) {
            case COINZ -> CoinZ.add(pl.getUuid(), r.amount());
            case KEY -> Crates.giveKey(pl, r.amount());
            case ITEM -> {
                ItemStack give = r.icon().copy();
                pl.getInventory().offerOrDrop(give);
            }
            case GRADE -> {
                // grade temporaire via le système de permissions (/perm settemp logique)
                Perms.apply((byte) 13, pl.getGameProfile().getName(), r.extra());
            }
        }
    }

    private static void deny(ServerPlayerEntity pl, String msg) {
        pl.sendMessage(Text.literal("§c🎟 " + msg), true);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    public static void sendUi(ServerPlayerEntity pl, boolean open) {
        if (pl == null) return;
        Entry e = get(pl.getUuid());
        int tier = tierOf(e.xp);
        List<BattlePassUiPayload.Cell> cells = new ArrayList<>(3 * TIER_COUNT);
        for (int row = 0; row < 3; row++) {
            boolean owned = row == 0 || (row == 1 ? e.gold : e.diamond);
            for (int t = 0; t < TIER_COUNT; t++) {
                Reward r = REWARDS[row][t];
                ItemStack icon = r == null ? ItemStack.EMPTY : r.icon().copy();
                String label = r == null ? "" : r.label();
                byte state;
                if (tier <= t) state = 0;                       // palier pas atteint
                else if (!owned) state = 3;                     // atteint mais rangée à acheter
                else if (e.isClaimed(row, t)) state = 2;        // réclamé
                else state = 1;                                 // réclamable
                cells.add(new BattlePassUiPayload.Cell((byte) row, (byte) t, icon, label, state));
            }
        }
        int secondsLeft = (int) Math.max(0, (SEASON_END_MS - System.currentTimeMillis()) / 1000L);
        ServerPlayNetworking.send(pl, new BattlePassUiPayload(open, e.xp, tier, XP_PER_TIER, TIER_COUNT,
                e.gold, e.diamond, CoinZ.balance(pl.getUuid()), GOLD_PRICE, DIAMOND_PRICE,
                secondsLeft, SEASON, cells));
    }

    // ── persistance JSON dossier monde ─────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_battlepass.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        root.addProperty("season", SEASON);
        JsonObject players = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("xp", e.xp);
            o.addProperty("gold", e.gold);
            o.addProperty("diamond", e.diamond);
            o.addProperty("c0", e.claimed[0]);
            o.addProperty("c1", e.claimed[1]);
            o.addProperty("c2", e.claimed[2]);
            o.addProperty("s", e.season);
            players.add(en.getKey().toString(), o);
        }
        root.add("players", players);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde battlepass impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("players")) return;
            for (var en : root.getAsJsonObject("players").entrySet()) {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.xp = o.get("xp").getAsLong();
                e.gold = o.has("gold") && o.get("gold").getAsBoolean();
                e.diamond = o.has("diamond") && o.get("diamond").getAsBoolean();
                e.claimed[0] = o.has("c0") ? o.get("c0").getAsLong() : 0;
                e.claimed[1] = o.has("c1") ? o.get("c1").getAsLong() : 0;
                e.claimed[2] = o.has("c2") ? o.get("c2").getAsLong() : 0;
                e.season = o.has("s") ? o.get("s").getAsInt() : SEASON;
                DATA.put(UUID.fromString(en.getKey()), e);
            }
            Harbor.LOGGER.info("Harbor — battlepass : {} joueur(s), saison {}.", DATA.size(), SEASON);
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement battlepass impossible", ex);
        }
    }
}
