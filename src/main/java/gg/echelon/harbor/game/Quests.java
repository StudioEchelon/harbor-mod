package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.QuestsActionPayload;
import gg.echelon.harbor.network.QuestsDataPayload;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;

/**
 * QUÊTES QUOTIDIENNES — 5 objectifs tirés chaque jour dans un pool de 32,
 * IDENTIQUES pour tout le serveur (tirage déterministe sur l'index du jour :
 * tout le monde parle des mêmes quêtes le soir même).
 *
 * <h2>Comment la progression est suivie</h2>
 * Chaque quête porte une {@link Metric} : une fonction qui lit un COMPTEUR
 * ABSOLU déjà tenu par le jeu (statistiques vanilla, solde d'Or, donjons
 * nettoyés, XP de métier…). Un sondage 1×/s par joueur connecté compare la
 * valeur à la précédente et n'ajoute que les DELTAS POSITIFS — un solde qui
 * baisse (on dépense son Or) ne fait donc jamais reculer une quête. Zéro
 * couplage : aucun système existant n'a eu besoin d'être modifié, et une
 * quête reste juste même si le joueur se déconnecte au milieu.
 *
 * <h2>Journée</h2>
 * La journée bascule à {@link #RESET_HOUR}h {@link #ZONE}, sur le temps RÉEL
 * ({@link System#currentTimeMillis()}) — jamais sur le temps du monde, qui
 * peut être figé ou accéléré par une commande.
 *
 * <h2>Récompenses</h2>
 * Or + XP de pass de combat (via {@link BattlePass#addXp}), parfois une clé de
 * caisse ou un item. Les 5 quêtes finies dans la journée débloquent le
 * <b>bonus de complétion</b> ({@link #BONUS_GOLD} / {@link #BONUS_XP} /
 * {@link #BONUS_KEYS}). Aucune CoinZ ici : c'est la monnaie premium.
 *
 * <p>Persistance : {@code harbor_quests.json}, SafeIO atomique, flush coalescé
 * 1×/min (pattern {@link Gold}).</p>
 */
public final class Quests {

    /** nombre de quêtes tirées chaque jour. */
    public static final int DAILY = 5;
    /** heure de bascule de la journée (fuseau du serveur de jeu). */
    public static final int RESET_HOUR = 5;
    public static final ZoneId ZONE = ZoneId.of("Europe/Paris");

    /** bonus de complétion des 5 quêtes du jour. */
    public static final int BONUS_GOLD = 600, BONUS_XP = 500, BONUS_KEYS = 2;

    private Quests() {}

    // ── modèle ─────────────────────────────────────────────────────────

    /** lit un compteur ABSOLU et monotone-par-morceaux pour un joueur. */
    @FunctionalInterface
    public interface Metric {
        long value(ServerPlayerEntity pl);
    }

    /**
     * une quête du pool. {@code goal} = delta à accumuler dans la journée.
     * {@code item}/{@code itemCount} : récompense matérielle occasionnelle
     * (null = aucune). {@code keys} : clés de caisse.
     */
    public record Quest(String id, String icon, String name, String desc, int goal,
                        int gold, int xp, int keys, Item item, int itemCount, Metric metric) {}

    private static final List<Quest> POOL = new ArrayList<>();

    // ── état par joueur ────────────────────────────────────────────────
    private static final class Entry {
        long day = Long.MIN_VALUE;      // index de journée du jeu en cours
        final long[] prog = new long[DAILY];
        final long[] last = new long[DAILY];   // dernière lecture brute (-1 = non amorcée)
        int claimed;                    // bitmask des quêtes réclamées
        boolean bonus;                  // bonus de complétion réclamé
        int perfectDays;                // journées 5/5 (statistique de fierté)

        Entry() { java.util.Arrays.fill(last, -1L); }
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static MinecraftServer server;
    private static volatile boolean dirty;

    // ═══════════════════════════════════════════════════════════════════
    //  INIT
    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        buildPool();

        PayloadTypeRegistry.playS2C().register(QuestsDataPayload.ID, QuestsDataPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(QuestsActionPayload.ID, QuestsActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(QuestsActionPayload.ID, (payload, ctx) ->
                ctx.player().server.execute(() -> handle(ctx.player(), payload)));

        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        // amorçage à la connexion : la 1re lecture des compteurs sert de base,
        // sinon tout l'historique du joueur compterait d'un coup.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            Entry e = get(pl.getUuid());
            rollIfNeeded(e);
            prime(pl, e);
        });

        Perf.tick("quests", srv -> {
            int t = srv.getTicks();
            if (t % 20 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) track(pl);
            }
            if (dirty && t % 1200 == 0) flushNow();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /daily uniquement : /quetes et /quests ouvrent désormais la LIGNE
            // de quêtes (l'arbre, cf. QuestLine) — l'entrée du pilier 2.
            for (String name : new String[]{"daily"}) {
                dispatcher.register(literal(name).executes(c -> {
                    ServerPlayerEntity pl = c.getSource().getPlayer();
                    if (pl != null) open(pl);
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

    // ═══════════════════════════════════════════════════════════════════
    //  JOURNÉE (temps RÉEL — jamais le temps du monde)
    // ═══════════════════════════════════════════════════════════════════

    /** index de la journée en cours (bascule à {@link #RESET_HOUR}h {@link #ZONE}). */
    public static long today() { return dayOf(System.currentTimeMillis()); }

    public static long dayOf(long ms) {
        ZonedDateTime z = Instant.ofEpochMilli(ms).atZone(ZONE).minusHours(RESET_HOUR);
        return z.toLocalDate().toEpochDay();
    }

    /** millisecondes restantes avant la prochaine réinitialisation. */
    public static long msUntilReset() {
        long now = System.currentTimeMillis();
        ZonedDateTime next = Instant.ofEpochMilli(now).atZone(ZONE)
                .minusHours(RESET_HOUR).toLocalDate().plusDays(1)
                .atStartOfDay(ZONE).plusHours(RESET_HOUR);
        return Math.max(0, next.toInstant().toEpochMilli() - now);
    }

    /** les {@link #DAILY} indices du pool tirés pour une journée donnée. */
    public static int[] indicesFor(long day) {
        List<Integer> all = new ArrayList<>(POOL.size());
        for (int i = 0; i < POOL.size(); i++) all.add(i);
        // mélange déterministe : même tirage pour tout le serveur, reproductible
        Random rng = new Random(day * 0x9E3779B97F4A7C15L ^ 0x5DEECE66DL);
        for (int i = all.size() - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = all.get(i); all.set(i, all.get(j)); all.set(j, tmp);
        }
        List<Integer> pick = new ArrayList<>(all.subList(0, Math.min(DAILY, all.size())));
        // ordre stable à l'écran (par difficulté croissante = Or croissant)
        pick.sort(Comparator.comparingInt(i -> POOL.get(i).gold()));
        int[] out = new int[pick.size()];
        for (int i = 0; i < out.length; i++) out[i] = pick.get(i);
        return out;
    }

    /** la quête du slot {@code slot} pour la journée en cours. */
    public static Quest questAt(int slot) {
        int[] idx = indicesFor(today());
        return slot < 0 || slot >= idx.length ? null : POOL.get(idx[slot]);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  SUIVI
    // ═══════════════════════════════════════════════════════════════════

    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    /** remet l'entrée à zéro si la journée a basculé. */
    private static void rollIfNeeded(Entry e) {
        long d = today();
        if (e.day == d) return;
        e.day = d;
        java.util.Arrays.fill(e.prog, 0L);
        java.util.Arrays.fill(e.last, -1L);
        e.claimed = 0;
        e.bonus = false;
        dirty = true;
    }

    /** (ré)amorce les bases de mesure sans créditer de progression. */
    private static void prime(ServerPlayerEntity pl, Entry e) {
        int[] idx = indicesFor(e.day);
        for (int i = 0; i < idx.length && i < DAILY; i++) {
            if (e.last[i] < 0) e.last[i] = safeMetric(POOL.get(idx[i]), pl);
        }
    }

    private static long safeMetric(Quest q, ServerPlayerEntity pl) {
        try { return q.metric().value(pl); } catch (Exception ex) { return 0L; }
    }

    /** sondage : n'accumule QUE les deltas positifs (dépenser n'annule rien). */
    private static void track(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        boolean rolled = e.day != today();
        rollIfNeeded(e);
        if (rolled) prime(pl, e);

        int[] idx = indicesFor(e.day);
        boolean changed = false;
        for (int i = 0; i < idx.length && i < DAILY; i++) {
            Quest q = POOL.get(idx[i]);
            long cur = safeMetric(q, pl);
            long prev = e.last[i];
            if (prev < 0) { e.last[i] = cur; continue; }
            if (cur < prev) { e.last[i] = cur; continue; }   // compteur remis à zéro
            if (cur == prev) continue;
            if (e.prog[i] >= q.goal()) { e.last[i] = cur; continue; }

            long before = e.prog[i];
            e.prog[i] = Math.min(q.goal(), e.prog[i] + (cur - prev));
            e.last[i] = cur;
            changed = true;
            if (before < q.goal() && e.prog[i] >= q.goal()) announceDone(pl, q);
        }
        if (changed) dirty = true;
    }

    private static void announceDone(ServerPlayerEntity pl, Quest q) {
        Notify.info(pl, Text.literal("📅 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Quête du jour terminée — ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(q.name()).setStyle(Chat.style(0xFFD060)))
                .append(Text.literal("  §7/quetes pour réclamer")));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.8f, 1.5f);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  RÉCLAMATION
    // ═══════════════════════════════════════════════════════════════════

    private static void handle(ServerPlayerEntity pl, QuestsActionPayload p) {
        switch (p.op()) {
            case QuestsActionPayload.OP_CLAIM -> claim(pl, p.slot());
            case QuestsActionPayload.OP_CLAIM_BONUS -> claimBonus(pl);
            default -> { }
        }
        open(pl);
    }

    /** toutes les quêtes du jour sont-elles terminées ? */
    public static boolean allDone(UUID id) {
        Entry e = get(id);
        rollIfNeeded(e);
        int[] idx = indicesFor(e.day);
        for (int i = 0; i < idx.length && i < DAILY; i++)
            if (e.prog[i] < POOL.get(idx[i]).goal()) return false;
        return idx.length > 0;
    }

    private static synchronized void claim(ServerPlayerEntity pl, int slot) {
        Entry e = get(pl.getUuid());
        rollIfNeeded(e);
        int[] idx = indicesFor(e.day);
        if (slot < 0 || slot >= idx.length || slot >= DAILY) return;
        if ((e.claimed & (1 << slot)) != 0) return;
        Quest q = POOL.get(idx[slot]);
        if (e.prog[slot] < q.goal()) return;

        e.claimed |= (1 << slot);
        dirty = true;
        payout(pl, q.gold(), q.xp(), q.keys(), q.item(), q.itemCount(), "quête : " + q.name());

        MutableText msg = Text.literal("📅 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal(q.name() + " — ").setStyle(Chat.style(0xE8F5EC)))
                .append(rewardText(q.gold(), q.xp(), q.keys(), q.item(), q.itemCount()));
        Notify.info(pl, msg);

        // annonce du bonus UNE seule fois : quand la dernière quête est réclamée
        int fullMask = (1 << Math.min(DAILY, idx.length)) - 1;
        if (!e.bonus && e.claimed == fullMask && allDone(pl.getUuid())) {
            Notify.info(pl, Text.literal("🏆 ").setStyle(Chat.style(0xFFD060))
                    .append(Text.literal("Journée parfaite ! Le bonus de complétion t'attend. ")
                            .setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal("§7/quetes")));
        }
    }

    private static synchronized void claimBonus(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        rollIfNeeded(e);
        if (e.bonus || !allDone(pl.getUuid())) return;
        // le bonus exige d'avoir réclamé les 5 quêtes (évite le double clic magique)
        int[] idx = indicesFor(e.day);
        int full = (1 << Math.min(DAILY, idx.length)) - 1;
        if ((e.claimed & full) != full) return;

        e.bonus = true;
        e.perfectDays++;          // une journée 5/5 de plus, comptée UNE fois
        dirty = true;
        payout(pl, BONUS_GOLD, BONUS_XP, BONUS_KEYS, null, 0, "bonus de complétion quotidien");

        Notify.info(pl, Text.literal("🏆 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("BONUS DE COMPLÉTION — ").setStyle(Chat.style(0xFFD060)))
                .append(rewardText(BONUS_GOLD, BONUS_XP, BONUS_KEYS, null, 0)));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1.0f);
    }

    private static void payout(ServerPlayerEntity pl, int gold, int xp, int keys,
                               Item item, int itemCount, String reason) {
        if (gold > 0) Gold.add(pl.getUuid(), gold);
        if (xp > 0) BattlePass.addXp(pl, xp, reason);
        if (keys > 0) Crates.giveKey(pl, keys);
        if (item != null && itemCount > 0) pl.getInventory().offerOrDrop(new ItemStack(item, itemCount));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.5f, 1.6f);
    }

    private static MutableText rewardText(int gold, int xp, int keys, Item item, int itemCount) {
        MutableText t = Text.literal(Gold.SYMBOL + " " + Gold.format(gold)).setStyle(Chat.style(Gold.COLOR));
        if (xp > 0) t.append(Text.literal("  🎟 " + xp + " XP").setStyle(Chat.style(0x8FD8FF)));
        if (keys > 0) t.append(Text.literal("  📦 " + keys + " clé" + (keys > 1 ? "s" : ""))
                .setStyle(Chat.style(0xF2B33D)));
        if (item != null && itemCount > 0) t.append(Text.literal("  🎁 ×" + itemCount + " ")
                .setStyle(Chat.style(0x5AE68C)).append(Text.translatable(item.getTranslationKey())));
        return t;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  ÉCRAN
    // ═══════════════════════════════════════════════════════════════════

    public static void open(ServerPlayerEntity pl) { send(pl, true); }

    public static void send(ServerPlayerEntity pl, boolean open) {
        Entry e = get(pl.getUuid());
        rollIfNeeded(e);
        prime(pl, e);
        int[] idx = indicesFor(e.day);
        List<QuestsDataPayload.Row> rows = new ArrayList<>(idx.length);
        for (int i = 0; i < idx.length && i < DAILY; i++) {
            Quest q = POOL.get(idx[i]);
            rows.add(new QuestsDataPayload.Row(q.icon(), q.name(), q.desc(),
                    e.prog[i], q.goal(), q.gold(), q.xp(), q.keys(),
                    q.item() == null ? "" : Registries.ITEM.getId(q.item()).toString(),
                    q.item() == null ? 0 : q.itemCount()));
        }
        int full = (1 << Math.min(DAILY, idx.length)) - 1;
        ServerPlayNetworking.send(pl, new QuestsDataPayload(rows, e.claimed, e.bonus,
                (e.claimed & full) == full && allDone(pl.getUuid()),
                msUntilReset(), BONUS_GOLD, BONUS_XP, BONUS_KEYS,
                Gold.balance(pl.getUuid()), e.perfectDays, open));
    }

    // ═══════════════════════════════════════════════════════════════════
    //  HOOKS PUBLICS (branchement optionnel par les autres systèmes)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Hooks « poussés » : le pool actuel n'en a pas besoin (toutes les quêtes
     * sont sondées), mais un système qui veut créditer explicitement une
     * quête d'événement peut appeler ceux-ci sans risque.
     */
    public static void bump(ServerPlayerEntity pl, String questId, long n) {
        if (pl == null || n <= 0) return;
        Entry e = get(pl.getUuid());
        rollIfNeeded(e);
        int[] idx = indicesFor(e.day);
        for (int i = 0; i < idx.length && i < DAILY; i++) {
            Quest q = POOL.get(idx[i]);
            if (!q.id().equals(questId)) continue;
            long before = e.prog[i];
            if (before >= q.goal()) return;
            e.prog[i] = Math.min(q.goal(), before + n);
            dirty = true;
            if (e.prog[i] >= q.goal()) announceDone(pl, q);
            return;
        }
    }

    public static void onHarpoonCatch(ServerPlayerEntity pl) { bump(pl, "harpon", 1); }
    public static void onDriftCollected(ServerPlayerEntity pl) { bump(pl, "debris", 1); }
    public static void onSale(ServerPlayerEntity pl, long gold) { bump(pl, "vente", gold); }

    // ═══════════════════════════════════════════════════════════════════
    //  MÉTRIQUES
    // ═══════════════════════════════════════════════════════════════════

    private static Metric custom(Identifier id) {
        return pl -> pl.getStatHandler().getStat(Stats.CUSTOM, id);
    }

    /** compteur vanilla en centimètres → mètres. */
    private static Metric customMeters(Identifier id) {
        return pl -> pl.getStatHandler().getStat(Stats.CUSTOM, id) / 100L;
    }

    private static Metric mined(Block... blocks) {
        return pl -> {
            long n = 0;
            for (Block b : blocks) n += pl.getStatHandler().getStat(Stats.MINED, b);
            return n;
        };
    }

    private static Metric used(Item... items) {
        return pl -> {
            long n = 0;
            for (Item it : items) n += pl.getStatHandler().getStat(Stats.USED, it);
            return n;
        };
    }

    private static Metric killed(EntityType<?>... types) {
        return pl -> {
            long n = 0;
            for (EntityType<?> t : types) n += pl.getStatHandler().getStat(Stats.KILLED, t);
            return n;
        };
    }

    private static final Block[] ORES = {
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
            Blocks.NETHER_QUARTZ_ORE, Blocks.NETHER_GOLD_ORE, Blocks.ANCIENT_DEBRIS,
    };

    private static final Block[] STONES = {
            Blocks.STONE, Blocks.COBBLESTONE, Blocks.DEEPSLATE, Blocks.COBBLED_DEEPSLATE,
            Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.TUFF, Blocks.CALCITE,
    };

    private static final Block[] LOGS = {
            Blocks.OAK_LOG, Blocks.SPRUCE_LOG, Blocks.BIRCH_LOG, Blocks.JUNGLE_LOG,
            Blocks.ACACIA_LOG, Blocks.DARK_OAK_LOG, Blocks.MANGROVE_LOG, Blocks.CHERRY_LOG,
    };

    private static final Block[] CROPS = {
            Blocks.WHEAT, Blocks.CARROTS, Blocks.POTATOES, Blocks.BEETROOTS,
            Blocks.MELON, Blocks.PUMPKIN, Blocks.SUGAR_CANE, Blocks.KELP, Blocks.KELP_PLANT,
    };

    private static final Item[] SEEDS = {
            Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS, Items.MELON_SEEDS, Items.PUMPKIN_SEEDS,
            Items.CARROT, Items.POTATO, Items.SUGAR_CANE, Items.KELP, Items.BAMBOO,
    };

    /** créatures marines (vanilla + faune Harbor). */
    private static EntityType<?>[] seaMobs() {
        return new EntityType<?>[]{
                EntityType.DROWNED, EntityType.GUARDIAN, EntityType.ELDER_GUARDIAN,
                EntityType.SQUID, EntityType.GLOW_SQUID, EntityType.PUFFERFISH,
                Harbor.SHARK, Harbor.BULL_SHARK, Harbor.KRAKEN, Harbor.KRAKEN_JUVENILE,
                Harbor.MORAY, Harbor.SIRENID, Harbor.SWORDFISH, Harbor.ABYSS_ANGLER,
                Harbor.JELLYFISH, Harbor.SEA_CREEPER, Harbor.SEA_ARCHER, Harbor.SEA_ENDERMAN,
        };
    }

    private static Metric goldEarned() { return pl -> Gold.balance(pl.getUuid()); }

    private static Metric dungeonClears() { return pl -> DungeonStats.clears(pl.getUuid()); }

    private static Metric jobXp(Jobs.Job job) { return pl -> Jobs.total(pl.getUuid(), job); }

    private static Metric jobXpAll() {
        return pl -> {
            long n = 0;
            for (Jobs.Job j : Jobs.Job.values()) n += Jobs.total(pl.getUuid(), j);
            return n;
        };
    }

    // ═══════════════════════════════════════════════════════════════════
    //  LE POOL (32 quêtes)
    // ═══════════════════════════════════════════════════════════════════

    private static void q(String id, String icon, String name, String desc, int goal,
                          int gold, int xp, int keys, Item item, int itemCount, Metric m) {
        POOL.add(new Quest(id, icon, name, desc, goal, gold, xp, keys, item, itemCount, m));
    }

    private static void buildPool() {
        if (!POOL.isEmpty()) return;

        // ── PÊCHE ──────────────────────────────────────────────────────
        q("peche_8", "🐟", "Pêche du jour", "Attrape 8 poissons à la canne.",
                8, 120, 200, 0, null, 0, custom(Stats.FISH_CAUGHT));
        q("peche_25", "🐟", "Marée abondante", "Attrape 25 poissons à la canne.",
                25, 280, 380, 1, null, 0, custom(Stats.FISH_CAUGHT));
        q("harpon", "🎯", "Fer de lance", "Gagne 250 XP de métier Pêcheur (canne, harpon, filet).",
                250, 220, 320, 0, null, 0, jobXp(Jobs.Job.PECHEUR));

        // ── MINE ───────────────────────────────────────────────────────
        q("mine_25", "⛏", "Filon du matin", "Mine 25 minerais.",
                25, 150, 220, 0, null, 0, mined(ORES));
        q("mine_70", "⛏", "Coup de pioche", "Mine 70 minerais.",
                70, 340, 420, 1, null, 0, mined(ORES));
        q("pierre_250", "⛏", "Percer la roche", "Casse 250 blocs de pierre.",
                250, 130, 190, 0, null, 0, mined(STONES));
        q("mine_fer", "⛏", "Fonte du port", "Mine 20 minerais de fer.",
                20, 170, 240, 0, Items.IRON_INGOT, 8,
                mined(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE));
        q("mine_diam", "✦", "Éclat des profondeurs", "Mine 3 minerais de diamant.",
                3, 400, 460, 1, null, 0,
                mined(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE));
        q("job_mineur", "⛏", "Sueur de mineur", "Gagne 300 XP de métier Mineur.",
                300, 240, 330, 0, null, 0, jobXp(Jobs.Job.MINEUR));

        // ── BÛCHERONNAGE ───────────────────────────────────────────────
        q("bois_60", "🌱", "Coupe franche", "Abats 60 bûches.",
                60, 140, 200, 0, null, 0, mined(LOGS));
        q("job_buch", "🌱", "Odeur de résine", "Gagne 250 XP de métier Bûcheron.",
                250, 220, 310, 0, null, 0, jobXp(Jobs.Job.BUCHERON));

        // ── COMBAT ─────────────────────────────────────────────────────
        q("mobs_30", "⚔", "Nettoyage de pont", "Élimine 30 monstres.",
                30, 200, 280, 0, null, 0, custom(Stats.MOB_KILLS));
        q("mobs_60", "⚔", "Bain de sang", "Élimine 60 monstres.",
                60, 380, 440, 1, null, 0, custom(Stats.MOB_KILLS));
        q("marins_15", "🌊", "Chasse sous-marine", "Élimine 15 créatures marines.",
                15, 260, 340, 0, null, 0, killed(seaMobs()));
        q("noyes_20", "☠", "Purge des noyés", "Élimine 20 noyés.",
                20, 230, 300, 0, null, 0, killed(EntityType.DROWNED));
        q("degats", "⚔", "Poigne de corsaire", "Inflige 500 points de dégâts.",
                500, 200, 280, 0, null, 0, pl -> pl.getStatHandler().getStat(Stats.CUSTOM, Stats.DAMAGE_DEALT) / 10L);
        q("job_chass", "☠", "Prime du chasseur", "Gagne 300 XP de métier Chasseur.",
                300, 240, 330, 0, null, 0, jobXp(Jobs.Job.CHASSEUR));
        q("squelettes", "☠", "Os et poudre", "Élimine 20 squelettes.",
                20, 210, 290, 0, Items.BONE, 16, killed(EntityType.SKELETON));
        q("creepers", "⚠", "Silence sur le pont", "Élimine 8 creepers.",
                8, 240, 320, 0, null, 0, killed(EntityType.CREEPER, Harbor.SEA_CREEPER));

        // ── AGRICULTURE ────────────────────────────────────────────────
        q("plante_30", "🌾", "Semailles", "Plante 30 graines ou boutures.",
                30, 150, 220, 0, null, 0, used(SEEDS));
        q("recolte_60", "🌾", "Moisson du bord", "Récolte 60 cultures.",
                60, 190, 260, 0, null, 0, mined(CROPS));
        q("osseux", "🌱", "Pouce vert", "Utilise 24 poudres d'os.",
                24, 140, 200, 0, null, 0, used(Items.BONE_MEAL));
        q("job_agri", "🌾", "Terre et sel", "Gagne 250 XP de métier Agriculteur.",
                250, 220, 310, 0, null, 0, jobXp(Jobs.Job.AGRICULTEUR));
        q("elevage", "🌾", "Basse-cour flottante", "Fais se reproduire 8 animaux.",
                8, 180, 250, 0, null, 0, custom(Stats.ANIMALS_BRED));

        // ── ARTISANAT / ALCHIMIE ───────────────────────────────────────
        q("alambic", "🧪", "Fioles et vapeurs", "Prépare des potions : 5 passages à l'alambic.",
                5, 230, 320, 0, Items.GLASS_BOTTLE, 6, custom(Stats.INTERACT_WITH_BREWINGSTAND));
        q("potion", "🧪", "Gorgée de courage", "Bois 3 potions.",
                3, 200, 280, 0, null, 0, used(Items.POTION));
        q("etabli", "📦", "Atelier du bord", "Utilise 20 fois l'établi.",
                20, 130, 190, 0, null, 0, custom(Stats.INTERACT_WITH_CRAFTING_TABLE));
        q("four", "🔥", "Braises du bord", "Utilise 25 fois le fourneau.",
                25, 130, 190, 0, null, 0, custom(Stats.INTERACT_WITH_FURNACE));

        // ── ÉCONOMIE ───────────────────────────────────────────────────
        q("vente", "⛃", "Bonne affaire", "Gagne 600 Or (vente, primes, butin).",
                600, 200, 300, 0, null, 0, goldEarned());
        q("or_1800", "⛃", "Coffre qui déborde", "Gagne 1 800 Or dans la journée.",
                1800, 450, 480, 1, null, 0, goldEarned());
        q("negoce", "📦", "Négoce de quai", "Commerce 6 fois avec un villageois.",
                6, 200, 270, 0, Items.EMERALD, 6, custom(Stats.TRADED_WITH_VILLAGER));

        // ── EXPLORATION / DONJON ───────────────────────────────────────
        q("donjon", "🏆", "Descente en donjon", "Termine un donjon.",
                1, 500, 550, 2, null, 0, dungeonClears());
        q("debris", "⚓", "Ratisser l'épave", "Ouvre 20 coffres.",
                20, 160, 230, 0, null, 0, custom(Stats.OPEN_CHEST));
        q("voile", "⛵", "Cap au large", "Parcours 2 000 m en bateau.",
                2000, 180, 250, 0, null, 0, customMeters(Stats.BOAT_ONE_CM));
        q("nage", "🌊", "Muscles de nageur", "Nage 800 m.",
                800, 160, 230, 0, null, 0, customMeters(Stats.SWIM_ONE_CM));
        q("marche", "🧭", "Arpenteur", "Parcours 3 000 m à pied.",
                3000, 150, 210, 0, null, 0, customMeters(Stats.WALK_ONE_CM));
        q("metiers", "★", "Homme à tout faire", "Gagne 700 XP de métier, toutes branches.",
                700, 320, 400, 1, null, 0, jobXpAll());

        Harbor.LOGGER.info("Harbor — Quêtes : pool de {} objectifs, {} tirés par jour.",
                POOL.size(), DAILY);
    }

    /** taille du pool (diagnostic / tests). */
    public static int poolSize() { return POOL.size(); }

    // ═══════════════════════════════════════════════════════════════════
    //  PERSISTANCE
    // ═══════════════════════════════════════════════════════════════════

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_quests.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            if (e.day == Long.MIN_VALUE) continue;
            JsonObject o = new JsonObject();
            o.addProperty("d", e.day);
            JsonArray prog = new JsonArray();
            for (long v : e.prog) prog.add(v);
            o.add("p", prog);
            JsonArray last = new JsonArray();
            for (long v : e.last) last.add(v);
            o.add("l", last);
            o.addProperty("c", e.claimed);
            o.addProperty("b", e.bonus);
            o.addProperty("f", e.perfectDays);
            root.add(en.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde quêtes impossible", e);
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
                e.day = o.get("d").getAsLong();
                JsonArray prog = o.getAsJsonArray("p");
                for (int i = 0; i < DAILY && i < prog.size(); i++) e.prog[i] = prog.get(i).getAsLong();
                JsonArray last = o.getAsJsonArray("l");
                for (int i = 0; i < DAILY && i < last.size(); i++) e.last[i] = last.get(i).getAsLong();
                e.claimed = o.has("c") ? o.get("c").getAsInt() : 0;
                e.bonus = o.has("b") && o.get("b").getAsBoolean();
                e.perfectDays = o.has("f") ? o.get("f").getAsInt() : 0;
                DATA.put(UUID.fromString(en.getKey()), e);
            }
            Harbor.LOGGER.info("Harbor — Quêtes : {} journal(aux) chargé(s).", DATA.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement quêtes impossible", e);
        }
    }
}
