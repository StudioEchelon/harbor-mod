package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.Block;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * VOTEPARTY — le compteur GLOBAL de votes du serveur et sa récompense
 * collective.
 *
 * <h2>Entrée</h2>
 * {@link #addVote(String)} est le point d'entrée unique, pensé pour être
 * appelé par le futur listener du service de vote externe (Votifier/webhook).
 * En attendant, {@code /vote add <joueur>} (permission
 * {@link PermNodes#VOTEADMIN}) l'appelle à la main. La méthode est SÛRE hors
 * thread serveur : elle re-planifie sur le thread principal.
 *
 * <h2>Déclenchement</h2>
 * Tous les {@link #TARGET} votes : annonce serveur, titre plein écran, pluie
 * de butin au-dessus de CHAQUE joueur connecté (étalée sur ~10 s pour que ça
 * se voie), clés de caisse, puis <b>{@link #BONUS_MINUTES} minutes de double
 * butin</b> — les blocs cassés relâchent leur loot en double, matérialisé par
 * une barre de boss visible de tous. Le surplus de votes est REPORTÉ sur le
 * cycle suivant (aucun vote perdu).
 *
 * <p>Progression consultable par {@code /voteparty}. Persistance :
 * {@code harbor_voteparty.json} (compteur, total, nombre de parties).</p>
 */
public final class Voteparty {

    /** votes nécessaires pour déclencher une voteparty. */
    public static final int TARGET = 25;
    /** durée du bonus de double butin, en minutes. */
    public static final int BONUS_MINUTES = 10;
    /** clés de caisse offertes à chaque joueur connecté. */
    public static final int PARTY_KEYS = 3;
    /** objets qui pleuvent par joueur. */
    public static final int RAIN_ITEMS = 14;

    private Voteparty() {}

    private static int votes;          // votes du cycle en cours
    private static int total;          // votes cumulés depuis toujours
    private static int parties;        // votepartys déclenchées

    private static MinecraftServer server;
    private static volatile boolean dirty;

    /** fin du bonus de double butin (ms serveur, 0 = pas de bonus). */
    private static long bonusUntil;
    private static ServerBossBar bar;

    /** pluie en cours : ticks restants. */
    private static int rainTicks;
    private static final Random RNG = new Random();

    // ═══════════════════════════════════════════════════════════════════
    //  INIT
    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());

        Perf.tick("voteparty", srv -> {
            if (rainTicks > 0) { rainTicks--; rainTick(srv); }
            if (bonusUntil > 0) tickBonus(srv);
            if (dirty && srv.getTicks() % 1200 == 0) flushNow();
        });

        // DOUBLE BUTIN : pendant la fenêtre, un bloc cassé relâche son loot
        // une seconde fois. Rien d'autre n'est touché — le bonus s'éteint tout
        // seul à l'expiration.
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) -> {
            if (!doubleLoot() || world.isClient()) return;
            if (!(world instanceof ServerWorld sw)) return;
            if (!(player instanceof ServerPlayerEntity sp)) return;
            if (sp.isCreative()) return;
            try {
                List<ItemStack> drops = Block.getDroppedStacks(state, sw, pos, be, sp,
                        sp.getMainHandStack());
                for (ItemStack st : drops)
                    if (!st.isEmpty()) Block.dropStack(sw, pos, st.copy());
            } catch (Exception ignored) {
                // un bloc exotique qui refuse le calcul de loot ne doit jamais
                // faire tomber le tick serveur.
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /voteparty : progression, lisible par tous
            for (String name : new String[]{"voteparty", "vp"}) {
                dispatcher.register(literal(name).executes(c -> {
                    ServerPlayerEntity pl = c.getSource().getPlayer();
                    if (pl == null) {
                        c.getSource().sendFeedback(() -> Text.literal(
                                "Voteparty " + votes + "/" + TARGET), false);
                        return 1;
                    }
                    report(pl);
                    return 1;
                }));
            }

            // /vote add <joueur> : se GREFFE sur le /vote existant (Brigadier
            // fusionne les enfants d'un littéral déjà enregistré).
            dispatcher.register(literal("vote")
                    .then(literal("add")
                            .requires(Perms.req(PermNodes.VOTEADMIN))
                            .then(argument("joueur", StringArgumentType.word())
                                    .suggests(Suggest.PLAYERS)
                                    .executes(c -> {
                                        String who = StringArgumentType.getString(c, "joueur");
                                        addVote(who);
                                        c.getSource().sendFeedback(() -> Text.literal(
                                                "Vote enregistré pour " + who
                                                        + " — " + votes + "/" + TARGET), false);
                                        return 1;
                                    })))
                    // /vote party : force le déclenchement (test / événement)
                    .then(literal("party")
                            .requires(Perms.req(PermNodes.VOTEADMIN))
                            .executes(c -> {
                                MinecraftServer srv = c.getSource().getServer();
                                srv.execute(() -> trigger(srv));
                                return 1;
                            })));
        });
    }

    public static synchronized void flushNow() {
        if (!dirty) return;
        dirty = false;
        save();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  API PUBLIQUE
    // ═══════════════════════════════════════════════════════════════════

    /** votes du cycle en cours. */
    public static int votes() { return votes; }
    /** votes nécessaires pour la prochaine voteparty. */
    public static int remaining() { return Math.max(0, TARGET - votes); }
    /** votes cumulés depuis la création du serveur. */
    public static int total() { return total; }
    /** votepartys déjà déclenchées. */
    public static int parties() { return parties; }

    /** le bonus de double butin est-il actif ? */
    public static boolean doubleLoot() {
        return bonusUntil > 0 && System.currentTimeMillis() < bonusUntil;
    }

    /** multiplicateur de butin courant (1 ou 2) — lisible par tout système. */
    public static int lootMultiplier() { return doubleLoot() ? 2 : 1; }

    /** millisecondes restantes de bonus (0 si inactif). */
    public static long bonusRemainingMs() {
        return doubleLoot() ? bonusUntil - System.currentTimeMillis() : 0L;
    }

    /**
     * UN VOTE VALIDÉ. Point d'entrée du service externe (Votifier, webhook…)
     * comme de la commande admin. Sûr hors thread serveur.
     *
     * @param playerName pseudo du votant (peut être hors ligne, ou {@code null}
     *                   pour un vote anonyme : seul le compteur global bouge)
     */
    public static void addVote(String playerName) {
        MinecraftServer srv = server;
        if (srv == null) return;
        if (!srv.isOnThread()) { srv.execute(() -> addVote(playerName)); return; }
        apply(srv, playerName);
    }

    private static synchronized void apply(MinecraftServer srv, String playerName) {
        votes++;
        total++;
        dirty = true;

        String who = playerName == null || playerName.isBlank() ? "Un marin" : playerName;
        // ROUTINIER → fil d'infos, jamais le chat : un vote toutes les quelques
        // minutes noierait la conversation. Jauge courte (10 crans) : le fil est
        // étroit, la version 20 crans reste pour /voteparty.
        MutableText line = Text.literal("🗳 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("‹" + who + "›").setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal(" a voté ! ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(gauge(votes, TARGET, 10) + " ").setStyle(Chat.style(0x2AA88C)))
                .append(Text.literal(votes + "/" + TARGET).setStyle(Chat.style(0xFFD060)));
        if (remaining() > 0)
            line.append(Text.literal("  (" + remaining() + " avant la VOTEPARTY)")
                    .setStyle(Chat.style(0x7C93A2)));
        Notify.infoAll(srv, line, Notify.GREEN);

        if (votes >= TARGET) {
            votes -= TARGET;          // report du surplus : aucun vote perdu
            trigger(srv);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  LA FÊTE
    // ═══════════════════════════════════════════════════════════════════

    /** déclenche une voteparty immédiatement (annonce + pluie + bonus). */
    public static synchronized void trigger(MinecraftServer srv) {
        if (srv == null) return;
        parties++;
        dirty = true;

        // ── annonce ──
        // ÉVÉNEMENT RARE : il reste très visible (titre plein écran + sons +
        // toast), mais il ne s'écrit plus dans le chat. Les 6 lignes avec
        // séparateurs sont remplacées par UNE ligne de fil qui reste
        // consultable, le spectacle passant par le titre.
        Notify.infoAll(srv, Text.literal("🎉 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("VOTEPARTY ! ").setStyle(Chat.style(0xFFD060)))
                .append(Text.literal(TARGET + " votes atteints — ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("📦 " + PARTY_KEYS + " clés · 🎁 butin qui pleut · ✦ double butin "
                        + BONUS_MINUTES + " min").setStyle(Chat.style(0x5AE68C))), Notify.GOLD);

        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            Notices.toast(pl, "🎉", "toast.harbor.voteparty",
                    String.valueOf(BONUS_MINUTES), Notices.GOLD);
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(6, 60, 16));
            pl.networkHandler.sendPacket(new TitleS2CPacket(
                    Text.literal("🎉 VOTEPARTY").setStyle(Chat.style(0xFFD060))));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                    Text.literal("Double butin pendant " + BONUS_MINUTES + " minutes !")
                            .setStyle(Chat.style(0x5AE68C))));
            Crates.giveKey(pl, PARTY_KEYS);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1.0f, 1.0f);
            pl.getServerWorld().playSound(null, pl.getBlockPos(),
                    SoundEvents.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, SoundCategory.PLAYERS, 0.9f, 1.0f);
        }

        // ── pluie de butin étalée sur ~10 s ──
        rainTicks = 200;

        // ── fenêtre de double butin ──
        bonusUntil = System.currentTimeMillis() + BONUS_MINUTES * 60_000L;
        if (bar == null)
            bar = new ServerBossBar(Text.literal("✦ DOUBLE BUTIN"), BossBar.Color.YELLOW, BossBar.Style.NOTCHED_10);
        bar.setPercent(1f);
        bar.clearPlayers();
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) bar.addPlayer(pl);
    }

    /** une salve de butin au-dessus de chaque joueur, ~2 objets/s. */
    private static void rainTick(MinecraftServer srv) {
        if (rainTicks % 10 != 0) return;
        int perWave = Math.max(1, RAIN_ITEMS / 20);
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            ServerWorld w = pl.getServerWorld();
            Vec3d p = pl.getPos();
            for (int i = 0; i < perWave; i++) {
                ItemStack st = rollLoot();
                double dx = (RNG.nextDouble() - 0.5) * 5.0;
                double dz = (RNG.nextDouble() - 0.5) * 5.0;
                ItemEntity ie = new ItemEntity(w, p.x + dx, p.y + 7.0 + RNG.nextDouble() * 3, p.z + dz, st);
                ie.setVelocity(0, -0.05, 0);
                ie.setPickupDelay(10);
                w.spawnEntity(ie);
            }
            if (rainTicks % 40 == 0)
                w.playSound(null, BlockPos.ofFloored(p), SoundEvents.ENTITY_ITEM_PICKUP,
                        SoundCategory.PLAYERS, 0.4f, 1.6f);
        }
    }

    /** table de butin de la pluie : commun → rare, poids décroissants. */
    private record Loot(Item item, int min, int max, int weight) {}

    private static final List<Loot> TABLE = new ArrayList<>(List.of(
            new Loot(Items.COAL, 4, 12, 22),
            new Loot(Items.IRON_INGOT, 2, 6, 18),
            new Loot(Items.COPPER_INGOT, 3, 8, 16),
            new Loot(Items.BREAD, 3, 8, 14),
            new Loot(Items.COOKED_COD, 3, 8, 14),
            new Loot(Items.REDSTONE, 6, 16, 12),
            new Loot(Items.LAPIS_LAZULI, 4, 10, 12),
            new Loot(Items.GOLD_INGOT, 1, 4, 10),
            new Loot(Items.EXPERIENCE_BOTTLE, 2, 6, 9),
            new Loot(Items.EMERALD, 1, 4, 8),
            new Loot(Items.OBSIDIAN, 2, 5, 6),
            new Loot(Items.ENDER_PEARL, 1, 2, 5),
            new Loot(Items.DIAMOND, 1, 2, 4),
            new Loot(Items.GOLDEN_APPLE, 1, 1, 2),
            new Loot(Items.NETHERITE_SCRAP, 1, 1, 1)));

    private static final int TOTAL_WEIGHT = TABLE.stream().mapToInt(Loot::weight).sum();

    private static ItemStack rollLoot() {
        int r = RNG.nextInt(TOTAL_WEIGHT);
        for (Loot l : TABLE) {
            r -= l.weight();
            if (r < 0) return new ItemStack(l.item(), l.min() + RNG.nextInt(l.max() - l.min() + 1));
        }
        return new ItemStack(Items.COAL, 4);
    }

    /** barre de boss du bonus + extinction propre. */
    private static void tickBonus(MinecraftServer srv) {
        long left = bonusUntil - System.currentTimeMillis();
        if (left <= 0) {
            bonusUntil = 0;
            if (bar != null) { bar.clearPlayers(); bar.setVisible(false); }
            Notify.infoAll(srv, Text.literal("✦ ").setStyle(Chat.style(0xF2B33D))
                    .append(Text.literal("Le double butin de la voteparty est terminé. Merci à tous les votants !")
                            .setStyle(Chat.style(0xA8D4EE))));
            return;
        }
        if (bar == null) return;
        if (srv.getTicks() % 20 != 0) return;
        bar.setVisible(true);
        bar.setPercent(Math.max(0f, Math.min(1f, left / (float) (BONUS_MINUTES * 60_000L))));
        long s = left / 1000L;
        bar.setName(Text.literal("✦ DOUBLE BUTIN — " + (s / 60) + ":" + String.format("%02d", s % 60)));
        // les nouveaux arrivants profitent de la barre eux aussi
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) bar.addPlayer(pl);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  /voteparty
    // ═══════════════════════════════════════════════════════════════════

    private static void report(ServerPlayerEntity pl) {
        pl.sendMessage(rule(), false);
        pl.sendMessage(Text.literal("🎉 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("VOTEPARTY").setStyle(Chat.style(0xFFD060))), false);
        MutableText line = Text.literal("   ").append(
                        Text.literal(gauge(votes, TARGET) + " ").setStyle(Chat.style(0x2AA88C)))
                .append(Text.literal(votes + " / " + TARGET + " votes").setStyle(Chat.style(0xE8F5EC)));
        pl.sendMessage(line, false);
        pl.sendMessage(Text.literal("   Encore ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(String.valueOf(remaining())).setStyle(Chat.style(0xFFD060)))
                .append(Text.literal(" vote(s) — /vote pour aider !").setStyle(Chat.style(0xA8D4EE))), false);
        pl.sendMessage(Text.literal("   Votes cumulés : ").setStyle(Chat.style(0xA8D4EE))
                .append(Text.literal(total + "  ·  " + parties + " voteparty(s)")
                        .setStyle(Chat.style(0xE8F5EC))), false);
        if (doubleLoot()) {
            long s = bonusRemainingMs() / 1000L;
            pl.sendMessage(Text.literal("   ✦ DOUBLE BUTIN actif — ").setStyle(Chat.style(0xF2B33D))
                    .append(Text.literal((s / 60) + " min " + (s % 60) + " s restantes")
                            .setStyle(Chat.style(0x5AE68C))), false);
        }
        pl.sendMessage(rule(), false);
    }

    /** filet de séparation — style explicite, pas de code § dans le texte. */
    private static MutableText rule() {
        return Text.literal(" ".repeat(50)).setStyle(
                Chat.style(0x33454F).withFormatting(Formatting.STRIKETHROUGH));
    }

    /** jauge texte ▰▱ sur 20 crans. */
    private static String gauge(int cur, int max) { return gauge(cur, max, 20); }

    /** jauge texte ▰▱ sur {@code cells} crans. */
    private static String gauge(int cur, int max, int cells) {
        int on = max <= 0 ? 0 : Math.min(cells, Math.round(cur * (float) cells / max));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < cells; i++) b.append(i < on ? '▰' : '▱');
        return b.toString();
    }

    // ═══════════════════════════════════════════════════════════════════
    //  PERSISTANCE
    // ═══════════════════════════════════════════════════════════════════

    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_voteparty.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        root.addProperty("votes", votes);
        root.addProperty("total", total);
        root.addProperty("parties", parties);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde voteparty impossible", e);
        }
    }

    private static void load() {
        votes = 0; total = 0; parties = 0;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.has("votes")) votes = root.get("votes").getAsInt();
            if (root.has("total")) total = root.get("total").getAsInt();
            if (root.has("parties")) parties = root.get("parties").getAsInt();
            Harbor.LOGGER.info("Harbor — Voteparty : {}/{} votes, {} party(s) déjà tenues.",
                    votes, TARGET, parties);
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement voteparty impossible", e);
        }
    }
}
