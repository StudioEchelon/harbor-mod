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
import net.minecraft.item.Item;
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
 * PASS DE COMBAT Harbor — 90 NIVEAUX, 3 voies (NORMALE / OR / DIAMANT).
 * Progression d'XP gagnée EN JOUANT (objectifs du journal, récompense
 * quotidienne, kraken, donjons, contrats, world events, temps de jeu —
 * event-driven, PAS de scan par tick).
 *
 * <p>Économie des voies : la voie OR se débloque en {@link Gold} (⛃, monnaie de
 * jeu — objectif de farm), la voie DIAMANT en {@link CoinZ} (❖, premium).
 *
 * <p>Courbe d'XP PROGRESSIVE : le niveau i→i+1 coûte {@code 800 + 19·i} XP
 * (800 au départ, 2 491 au niveau 89→90). Total saison : 148 095 XP.
 *
 * <p>Autorité 100 % serveur : achat de voie et réclamation de palier revalidés
 * ici. Récompenses réclamées PERSISTÉES par saison (bitmask 128 bits par voie
 * — 90 paliers ne tiennent pas dans un long). Sync à l'ouverture et sur
 * changement, jamais par tick.
 */
public final class BattlePass {

    // ── saison ──────────────────────────────────────────────────────────
    public static final int SEASON = 1;
    /** fin de saison (constante) : ~30 septembre 2026. Réinitialisation à la bascule. */
    public static final long SEASON_END_MS = 1790726400000L;

    // ── barème : 90 niveaux, courbe progressive ─────────────────────────
    public static final int TIER_COUNT = 90;
    /** XP pour passer du niveau i au niveau i+1 (i base 0) : 800 → 2 491. */
    private static final int XP_BASE = 800, XP_STEP = 19;
    /** total d'XP de la saison (somme de la courbe) — utile aux bilans. */
    public static final long SEASON_TOTAL_XP;
    static {
        long tot = 0;
        for (int i = 0; i < TIER_COUNT; i++) tot += xpNeed(i);
        SEASON_TOTAL_XP = tot;   // 148 095
    }

    /** coût du niveau i→i+1 (i ∈ [0, TIER_COUNT[). */
    public static int xpNeed(int i) { return XP_BASE + XP_STEP * i; }

    // ── prix des voies : OR en Or (⛃, farm), DIAMANT en CoinZ (❖, premium) ──
    public static final int GOLD_PRICE = 2500;      // ⛃ Or — objectif de mi-saison
    public static final int DIAMOND_PRICE = 1200;   // ❖ CoinZ — ordre de grandeur premium

    /** version du fichier de persistance : 2 = 90 niveaux / bitmask 128 bits.
     *  Un fichier plus ancien (10 paliers) est IGNORÉ proprement au chargement. */
    private static final int FILE_FMT = 2;

    private BattlePass() {}

    // ── récompenses ──────────────────────────────────────────────────────
    private enum Kind { COINZ, KEY, ITEM, GRADE, COSMETIC, FINALE }

    private record Reward(Kind kind, ItemStack icon, int amount, String label, String extra) {}

    /** récompense en OR (monnaie de jeu) — l'enum garde son nom historique
     *  COINZ mais paie en {@link Gold} : une récompense gagnée en jouant. */
    private static Reward coinz(int n) {
        return new Reward(Kind.COINZ, new ItemStack(Items.GOLD_INGOT), n, Gold.format(n) + " Or", null);
    }
    private static Reward keys(int n) {
        return new Reward(Kind.KEY, new ItemStack(HarborBlocks.CRATE_KEY), n,
                n + " clé" + (n > 1 ? "s" : ""), null);
    }
    private static Reward item(Item it, int n, String label) {
        return new Reward(Kind.ITEM, new ItemStack(it, n), n, label, null);
    }
    /** grade temporaire. extra = "grade|durée" (cf. /perm settemp). */
    private static Reward grade(String label, String gradeAndDur) {
        return new Reward(Kind.GRADE, new ItemStack(Items.NETHER_STAR), 1, label, gradeAndDur);
    }
    /** cosmétique débloqué par code ({@link Cosmetics#unlock}). extra = id catalogue. */
    private static Reward cosmetic(String label, String id, Item icon) {
        return new Reward(Kind.COSMETIC, new ItemStack(icon), 1, label, id);
    }
    /** récompense FINALE de saison (niveau 90 diamant) : 3 trésors dorés + couronne. */
    private static Reward finale() {
        return new Reward(Kind.FINALE, new ItemStack(HarborBlocks.GOLDEN_TREASURE, 3), 3,
                "Couronne + 3 trésors dorés", "crown");
    }

    /**
     * REWARDS[row][tier] — row 0 normale, 1 or, 2 diamant. Longueur = TIER_COUNT.
     * Table GÉNÉRÉE (motifs déterministes + jalons explicites) : AUCUNE case
     * vide, jalons plus gros tous les 5/10 niveaux, montée en valeur avec le
     * niveau. Voir le motif de chaque voie ci-dessous.
     */
    private static final Reward[][] REWARDS = new Reward[3][TIER_COUNT];
    static {
        for (int t = 1; t <= TIER_COUNT; t++) {
            int i = t - 1;
            REWARDS[0][i] = freeReward(t);
            REWARDS[1][i] = goldReward(t);
            REWARDS[2][i] = diamondReward(t);
        }
    }

    /** VOIE NORMALE — Or régulier, consommables, clés, échelonium aux jalons
     *  10/25/50/75, trésor doré au 90. */
    private static Reward freeReward(int t) {
        if (t == 90) return item(HarborBlocks.GOLDEN_TREASURE, 1, "Trésor doré");
        if (t == 10) return item(HarborBlocks.ECHELONIUM, 2, "2 échelonium");
        if (t == 25) return item(HarborBlocks.ECHELONIUM, 3, "3 échelonium");
        if (t == 50) return item(HarborBlocks.ECHELONIUM, 4, "4 échelonium");
        if (t == 75) return item(HarborBlocks.ECHELONIUM, 5, "5 échelonium");
        if (t % 10 == 0) return keys(2);                    // 20/30/40/60/70/80
        if (t % 5 == 0) return coinz(40 + t);               // 5/15/35/45/55/65/85
        if (t % 10 == 7) return keys(1);                    // 7/17/27/…
        return switch (t % 4) {
            case 1 -> coinz(15 + t / 2);
            case 2 -> item(Items.BREAD, 6 + t / 10, (6 + t / 10) + " pains");
            case 3 -> item(Items.OAK_PLANKS, 12 + t / 5, (12 + t / 5) + " planches");
            default -> item(HarborBlocks.LIGHT_BULLETS, 12 + t / 6, (12 + t / 6) + " balles");
        };
    }

    /** VOIE OR — plus d'Or, clés fréquentes, zircon, équipement du mod aux
     *  dizaines, échelonium régulier, 2 trésors dorés au 90. */
    private static Reward goldReward(int t) {
        if (t == 90) return item(HarborBlocks.GOLDEN_TREASURE, 2, "2 trésors dorés");
        if (t % 10 == 0) return switch (t) {                // équipement aux dizaines
            case 10 -> item(HarborBlocks.HARPOON, 1, "Harpon");
            case 20 -> item(HarborBlocks.DIVING_HELMET, 1, "Casque de plongée");
            case 30 -> item(HarborBlocks.HARPOON_GUN, 1, "Fusil-harpon");
            case 40 -> item(HarborBlocks.PIRATE_PISTOL, 1, "Pistolet pirate");
            case 50 -> item(HarborBlocks.ZIRCON_CHESTPLATE, 1, "Plastron zircon");
            case 60 -> item(HarborBlocks.TROMBLON, 1, "Tromblon");
            case 70 -> item(HarborBlocks.REVOLVER, 1, "Revolver");
            default -> item(HarborBlocks.CANNON_ITEM, 1, "Canon");   // 80
        };
        if (t % 10 == 5) return keys(2);
        if (t % 10 == 3) return item(HarborBlocks.ZIRCON_INGOT, 2 + t / 20, (2 + t / 20) + " zircons");
        if (t % 10 == 8) return item(HarborBlocks.ECHELONIUM, 1 + t / 30, (1 + t / 30) + " échelonium");
        if (t % 10 == 7) return keys(1);
        return coinz(30 + t);
    }

    /** VOIE DIAMANT — prestige : cosmétiques, gros paquets d'Or, échelonium
     *  généreux, trésors dorés, et LA récompense finale au 90. */
    private static Reward diamondReward(int t) {
        if (t == 90) return finale();
        if (t == 25) return cosmetic("Cape écarlate", "cape_crimson", Items.RED_BANNER);
        if (t == 45) return cosmetic("Tricorne", "tricorne", HarborBlocks.PIRATE_HAT);
        if (t == 70) return cosmetic("Cape Echelon", "cape_echelon", Items.BLUE_BANNER);
        if (t % 15 == 0) return item(HarborBlocks.GOLDEN_TREASURE, 1, "Trésor doré");  // 15/30/60/75
        if (t % 10 == 0) return coinz(250 + 8 * t);          // 10/20/40/50/80
        if (t % 10 == 5) return item(HarborBlocks.ECHELONIUM, 2 + t / 15, (2 + t / 15) + " échelonium");
        if (t % 10 == 7) return keys(3);
        if (t % 10 == 2) return keys(2);
        return coinz(120 + 4 * t);
    }

    // ── état joueur ──────────────────────────────────────────────────────
    private static final class Entry {
        long xp;
        boolean gold, diamond;
        /** bitmask des paliers réclamés : 128 bits par voie (90 > 64). */
        long[] claimedLo = new long[3];
        long[] claimedHi = new long[3];
        int season = SEASON;

        boolean isClaimed(int row, int tier) {
            return tier < 64 ? (claimedLo[row] & (1L << tier)) != 0
                    : (claimedHi[row] & (1L << (tier - 64))) != 0;
        }
        void setClaimed(int row, int tier) {
            if (tier < 64) claimedLo[row] |= 1L << tier;
            else claimedHi[row] |= 1L << (tier - 64);
        }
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
            e.claimedLo = new long[3]; e.claimedHi = new long[3]; e.season = SEASON;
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
            Notify.info(pl, Text.literal("🎟 ").setStyle(Chat.style(0x5AE68C))
                    .append(Text.literal("Pass de combat — niveau " + after + " atteint ! ")
                            .setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal("§7/battlepass")));
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.5f);
        }
        // rafraîchit l'écran s'il est ouvert (le client le redemande aussi périodiquement)
        sendUi(pl, false);
    }

    /** niveau atteint pour un total d'XP, sur la courbe progressive. */
    private static int tierOf(long xp) {
        long rest = xp;
        for (int i = 0; i < TIER_COUNT; i++) {
            int need = xpNeed(i);
            if (rest < need) return i;
            rest -= need;
        }
        return TIER_COUNT;
    }

    /** XP déjà accumulée DANS le niveau courant (pour la jauge client). */
    private static int xpInto(long xp) {
        long rest = xp;
        for (int i = 0; i < TIER_COUNT; i++) {
            int need = xpNeed(i);
            if (rest < need) return (int) rest;
            rest -= need;
        }
        return 0;   // pass terminé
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

    /** achat d'une voie : OR débité en {@link Gold} (⛃), DIAMANT en {@link CoinZ} (❖). */
    private static void buyRow(ServerPlayerEntity pl, int row) {
        Entry e = get(pl.getUuid());
        boolean owned = row == 1 ? e.gold : e.diamond;
        if (owned) { deny(pl, "Voie déjà débloquée."); return; }
        if (row == 1) {
            if (!Gold.trySpend(pl.getUuid(), GOLD_PRICE)) {
                deny(pl, "Or insuffisant (" + Gold.format(GOLD_PRICE) + " ⛃ requis).");
                return;
            }
            e.gold = true;
        } else {
            if (!CoinZ.trySpend(pl.getUuid(), DIAMOND_PRICE)) {
                deny(pl, "Solde CoinZ insuffisant (" + CoinZ.format(DIAMOND_PRICE) + " ❖ requis).");
                return;
            }
            CoinZ.flushNow();   // argent réel : durabilité immédiate
            e.diamond = true;
        }
        save();
        Notify.info(pl, Text.literal("🎟 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Voie " + (row == 1 ? "OR" : "DIAMANT")
                        + " débloquée ! Réclame tes niveaux atteints.").setStyle(Chat.style(0xE8F5EC))));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_REWARD, SoundCategory.PLAYERS, 0.8f, 1.1f);
    }

    private static void claim(ServerPlayerEntity pl, int row, int tier) {
        if (row < 0 || row > 2 || tier < 0 || tier >= TIER_COUNT) return;
        Entry e = get(pl.getUuid());
        // voie possédée ?
        boolean owned = row == 0 || (row == 1 ? e.gold : e.diamond);
        if (!owned) { deny(pl, "Débloque d'abord cette voie."); return; }
        // niveau atteint ?
        if (tierOf(e.xp) <= tier) { deny(pl, "Niveau pas encore atteint."); return; }
        if (e.isClaimed(row, tier)) { deny(pl, "Déjà réclamé."); return; }
        Reward r = REWARDS[row][tier];
        if (r == null) { e.setClaimed(row, tier); save(); return; }
        grant(pl, r);
        e.setClaimed(row, tier);
        save();
        Notify.info(pl, Text.literal("🎁 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Récompense réclamée : ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(r.label()).setStyle(Chat.style(0x5AE68C))));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                gg.echelon.harbor.HarborSounds.UI_REWARD, SoundCategory.PLAYERS, 0.9f, 1.3f);
    }

    private static void grant(ServerPlayerEntity pl, Reward r) {
        switch (r.kind()) {
            case COINZ -> Gold.add(pl.getUuid(), r.amount());   // récompense de jeu → Or
            case KEY -> Crates.giveKey(pl, r.amount());
            case ITEM -> {
                ItemStack give = r.icon().copy();
                pl.getInventory().offerOrDrop(give);
            }
            case GRADE -> {
                // grade temporaire via le système de permissions (/perm settemp logique)
                Perms.apply((byte) 13, pl.getGameProfile().getName(), r.extra());
            }
            case COSMETIC -> Cosmetics.unlock(pl, r.extra());
            case FINALE -> {
                pl.getInventory().offerOrDrop(new ItemStack(HarborBlocks.GOLDEN_TREASURE, 3));
                Cosmetics.unlock(pl, r.extra());   // la couronne, cosmétique premium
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
        int into = xpInto(e.xp);
        int need = tier >= TIER_COUNT ? 0 : xpNeed(tier);
        List<BattlePassUiPayload.Cell> cells = new ArrayList<>(3 * TIER_COUNT);
        for (int row = 0; row < 3; row++) {
            boolean owned = row == 0 || (row == 1 ? e.gold : e.diamond);
            for (int t = 0; t < TIER_COUNT; t++) {
                Reward r = REWARDS[row][t];
                ItemStack icon = r == null ? ItemStack.EMPTY : r.icon().copy();
                String label = r == null ? "" : r.label();
                byte state;
                if (tier <= t) state = 0;                       // niveau pas atteint
                else if (!owned) state = 3;                     // atteint mais voie à acheter
                else if (e.isClaimed(row, t)) state = 2;        // réclamé
                else state = 1;                                 // réclamable
                cells.add(new BattlePassUiPayload.Cell((byte) row, (byte) t, icon, label, state));
            }
        }
        int secondsLeft = (int) Math.max(0, (SEASON_END_MS - System.currentTimeMillis()) / 1000L);
        ServerPlayNetworking.send(pl, new BattlePassUiPayload(open, e.xp, tier, into, need, TIER_COUNT,
                e.gold, e.diamond, Gold.balance(pl.getUuid()), CoinZ.balance(pl.getUuid()),
                GOLD_PRICE, DIAMOND_PRICE, secondsLeft, SEASON, cells));
    }

    // ── persistance JSON dossier monde ─────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_battlepass.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        root.addProperty("fmt", FILE_FMT);
        root.addProperty("season", SEASON);
        JsonObject players = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("xp", e.xp);
            o.addProperty("gold", e.gold);
            o.addProperty("diamond", e.diamond);
            for (int r = 0; r < 3; r++) {
                o.addProperty("c" + r + "l", e.claimedLo[r]);
                o.addProperty("c" + r + "h", e.claimedHi[r]);
            }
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
            // MIGRATION : ancien format (10 paliers, bitmask 64 bits, pas de « fmt »)
            // → progression de test, on repart proprement à zéro SANS crasher.
            int fmt = root.has("fmt") ? root.get("fmt").getAsInt() : 1;
            if (fmt != FILE_FMT) {
                Harbor.LOGGER.info("Harbor — battlepass : ancien format {} détecté "
                        + "(pass 10 paliers) → progression ignorée, reset saison {} (90 niveaux).",
                        fmt, SEASON);
                return;
            }
            if (!root.has("players")) return;
            for (var en : root.getAsJsonObject("players").entrySet()) {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.xp = o.get("xp").getAsLong();
                e.gold = o.has("gold") && o.get("gold").getAsBoolean();
                e.diamond = o.has("diamond") && o.get("diamond").getAsBoolean();
                for (int r = 0; r < 3; r++) {
                    e.claimedLo[r] = o.has("c" + r + "l") ? o.get("c" + r + "l").getAsLong() : 0;
                    e.claimedHi[r] = o.has("c" + r + "h") ? o.get("c" + r + "h").getAsLong() : 0;
                }
                e.season = o.has("s") ? o.get("s").getAsInt() : SEASON;
                DATA.put(UUID.fromString(en.getKey()), e);
            }
            Harbor.LOGGER.info("Harbor — battlepass : {} joueur(s), saison {}.", DATA.size(), SEASON);
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement battlepass impossible", ex);
        }
    }
}
