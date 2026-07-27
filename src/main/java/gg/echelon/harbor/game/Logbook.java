package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.LogbookDataPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * JOURNAL DE BORD — le cœur onboarding/rétention du serveur :
 * • 10 objectifs de découverte (radeau, plongée, clan, kraken…) avec
 *   récompenses (clés de crate + émeraudes) et annonce stylée au joueur ;
 * • statistiques de mer (distance, profondeur max, krakens/requins, pêche) ;
 * • récompense de connexion quotidienne avec série (streak) sur 7 jours.
 * /journal ou touche J côté client. Persistance JSON dans le monde,
 * scan par joueur limité à 1 fois par seconde, sauvegarde toutes les 5 min.
 */
public final class Logbook {

    /** un objectif du journal : icône, nom, description, récompense. */
    public record Quest(String icon, String name, String desc, int keys, int emeralds) {}

    public static final Quest[] QUESTS = {
            new Quest("⛵", "Le pied marin", "Monte sur un radeau.", 1, 0),
            new Quest("🧭", "Cap au large", "Parcours 500 m en mer.", 1, 8),
            new Quest("🤿", "Première plongée", "Descends à 30 m de profondeur.", 1, 0),
            new Quest("🌑", "L'appel des abysses", "Atteins 35 m de profondeur.", 2, 0),
            new Quest("🐟", "Pêche du jour", "Attrape 5 poissons à la canne.", 0, 8),
            new Quest("⚔", "Esprit d'équipage", "Rejoins ou crée un clan (/clan).", 1, 0),
            new Quest("🗳", "Citoyen du port", "Vote pour Harbor (/vote).", 1, 0),
            new Quest("🏠", "Port d'attache", "Pose ton ancre (/ancre poser).", 0, 8),
            new Quest("⌛", "Vieux loup de mer", "Navigue 1 heure sur Harbor.", 2, 0),
            new Quest("🐙", "Tueur de légende", "Terrasse un kraken.", 3, 16),
            new Quest("🪝", "Premier butin", "Attrape une caisse à la dérive.", 1, 4),
    };

    // index publics pour les déclencheurs externes (Homes, FirstCatch…)
    public static final int Q_RAFT = 0, Q_SAIL = 1, Q_DIVE = 2, Q_ABYSS = 3, Q_FISH = 4,
            Q_CLAN = 5, Q_VOTE = 6, Q_HOME = 7, Q_HOUR = 8, Q_KRAKEN = 9, Q_LOOT = 10;

    private static final class Entry {
        long quests;        // bitmask des objectifs accomplis
        double dist;        // distance en mer (blocs)
        int depth;          // profondeur max atteinte (m)
        int krakens, sharks;
        int streak;         // série de connexions quotidiennes
        long lastClaim = -1; // epoch-day de la dernière récompense réclamée
    }

    private static final Map<UUID, Entry> DATA = new HashMap<>();
    private static final Map<UUID, Vec3d> LAST_POS = new HashMap<>();
    private static MinecraftServer server;
    private static boolean dirty;

    private Logbook() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (dirty) save(); });

        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C().register(
                LogbookDataPayload.ID, LogbookDataPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playS2C().register(
                gg.echelon.harbor.network.QuestToastPayload.ID, gg.echelon.harbor.network.QuestToastPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.playC2S().register(
                gg.echelon.harbor.network.LogbookActionPayload.ID,
                gg.echelon.harbor.network.LogbookActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(
                gg.echelon.harbor.network.LogbookActionPayload.ID, (payload, context) ->
                        context.server().execute(() -> {
                            if (payload.op() == 0) claimDaily(context.player());
                            else sendData(context.player());
                        }));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                LAST_POS.remove(handler.player.getUuid()));

        // rappel de connexion : objectifs restants + récompense du jour (au joueur seul)
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            Entry e = get(pl.getUuid());
            MutableText line = Text.literal("📜 ").setStyle(Chat.style(0xF2B33D))
                    .append(Text.literal("Journal de bord — ").setStyle(Chat.style(0xE8F5EC)))
                    .append(Text.literal(Long.bitCount(e.quests) + "/" + QUESTS.length + " objectifs")
                            .setStyle(Chat.style(0x5AE68C)));
            if (e.lastClaim != today()) {
                line.append(Text.literal("  🎁 récompense du jour à réclamer")
                        .setStyle(Chat.style(0xFFD060)));
            }
            line.append(Text.literal("  ▸ touche J").setStyle(Chat.style(0x8FD8FF)));
            line.append(Text.literal("  📘 /wiki").setStyle(Chat.style(0xF2B33D)));
            pl.sendMessage(line, false);
        });

        // kills légendaires (kraken/requin) — event, pas de scan
        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killed) -> {
            if (!(entity instanceof ServerPlayerEntity pl)) return;
            if (killed instanceof gg.echelon.harbor.entity.KrakenEntity) {
                get(pl.getUuid()).krakens++;
                dirty = true;
                trigger(pl, Q_KRAKEN);
                BattlePass.addXp(pl, 400, "kraken");
            } else if (killed instanceof gg.echelon.harbor.entity.SharkEntity) {
                get(pl.getUuid()).sharks++;
                dirty = true;
            }
        });

        // suivi passif : 1 passe par seconde et par joueur, sauvegarde 5 min
        Perf.tick("journal", srv -> {
            if (srv.getTicks() % 20 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) tickPlayer(pl);
            }
            // trickle d'XP de battlepass pour le temps de jeu : 1 fois/minute (gaté, pas de scan)
            if (srv.getTicks() % 1200 == 0) {
                for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList())
                    BattlePass.addXp(pl, 20, "temps de jeu");
            }
            if (dirty && srv.getTicks() % 6000 == 0) { save(); dirty = false; }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("journal").executes(ctx -> {
                    ServerPlayerEntity pl = ctx.getSource().getPlayer();
                    if (pl == null) return 0;
                    sendData(pl);
                    return 1;
                })));
    }

    private static Entry get(UUID id) { return DATA.computeIfAbsent(id, k -> new Entry()); }

    private static boolean done(Entry e, int idx) { return (e.quests & (1L << idx)) != 0; }

    // ── suivi par joueur (toutes les 20 ticks) ─────────────────────────
    private static void tickPlayer(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        UUID id = pl.getUuid();

        // « Le pied marin » : le radeau n'est plus une entité qu'on chevauche,
        // c'est une STRUCTURE STATIQUE dans le monde-radeau privé. Être debout
        // sur du solide dans un monde-mer Harbor = être sur son radeau (ces
        // dimensions n'ont pas d'autre terre ferme qu'un pont de radeau).
        boolean inSeaWorld = Rafts.isSeaWorld(pl.getServerWorld());
        boolean onRaft = (inSeaWorld && pl.isOnGround() && !pl.isTouchingWater())
                || pl.getRootVehicle() instanceof gg.echelon.harbor.entity.SubmarineEntity;
        if (onRaft) trigger(pl, Q_RAFT);

        // distance en mer : delta horizontal (garde anti-téléport à 32 blocs).
        // On compte tout déplacement dans une dimension-mer Harbor : sans ça,
        // le retrait du raft-entité rendait « Cap au large » (et toute la
        // branche VOILE des succès, adossée à distM) quasi inatteignable.
        boolean atSea = onRaft || inSeaWorld || pl.isTouchingWater()
                || pl.getRootVehicle() instanceof net.minecraft.entity.vehicle.BoatEntity;
        Vec3d pos = pl.getPos();
        Vec3d last = LAST_POS.put(id, pos);
        if (atSea && last != null) {
            double dx = pos.x - last.x, dz = pos.z - last.z;
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > 0.01 && d < 32) {
                e.dist += d;
                dirty = true;
                if (e.dist >= 500) trigger(pl, Q_SAIL);
            }
        }

        // profondeur max (sous l'eau, dans un monde-mer uniquement — la surface
        // de référence dépend du monde : océan/rafts = 384, Haute Mer = 63)
        if (inSeaWorld && pl.isSubmergedInWater()) {
            int depth = (int) (Rafts.seaSurfaceY(pl.getServerWorld()) - pl.getEyeY());
            if (depth > e.depth) { e.depth = depth; dirty = true; }
            if (e.depth >= 30) trigger(pl, Q_DIVE);
            if (e.depth >= 35) trigger(pl, Q_ABYSS);
        }

        // objectifs adossés à des systèmes existants (lectures en mémoire)
        if (!done(e, Q_FISH) && fishCaught(pl) >= 5) trigger(pl, Q_FISH);
        if (!done(e, Q_CLAN) && Clans.of(id) != null) trigger(pl, Q_CLAN);
        if (!done(e, Q_VOTE) && Votes.count(id) >= 1) trigger(pl, Q_VOTE);
        if (!done(e, Q_HOUR) && playTicks(pl) >= 72000) trigger(pl, Q_HOUR);
    }

    private static int fishCaught(ServerPlayerEntity pl) {
        return pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.FISH_CAUGHT));
    }

    private static long playTicks(ServerPlayerEntity pl) {
        return pl.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME));
    }

    /** vrai si l'objectif est déjà accompli (accès externe : FirstCatch…). */
    public static boolean isDone(ServerPlayerEntity pl, int idx) {
        return done(get(pl.getUuid()), idx);
    }

    /** distance cumulée en mer (blocs) — accès externe (Achievements). */
    public static double distM(UUID id) { return get(id).dist; }

    /** profondeur max atteinte (m) — accès externe (Achievements). */
    public static int depthM(UUID id) { return get(id).depth; }

    /** krakens / requins tués — accès externe (Achievements). */
    public static int krakens(UUID id) { return get(id).krakens; }
    public static int sharks(UUID id) { return get(id).sharks; }

    /** série de connexions quotidiennes — accès externe (Achievements). */
    public static int streak(UUID id) { return get(id).streak; }

    /** accomplit un objectif (idempotent) : annonce au joueur + récompense. */
    public static void trigger(ServerPlayerEntity pl, int idx) {
        Entry e = get(pl.getUuid());
        if (done(e, idx)) return;
        e.quests |= 1L << idx;
        dirty = true;

        Quest q = QUESTS[idx];
        MutableText out = Text.literal("📜 ").setStyle(Chat.style(0xF2B33D))
                .append(Text.literal("Objectif accompli — ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(q.icon() + " " + q.name()).setStyle(Chat.style(0x5AE68C)));
        if (q.keys() > 0) out.append(Text.literal("  +" + q.keys() + " clé" + (q.keys() > 1 ? "s" : ""))
                .setStyle(Chat.style(0xFFD060)));
        if (q.emeralds() > 0) out.append(Text.literal("  +" + q.emeralds() + " émeraudes")
                .setStyle(Chat.style(0x9BE8A7)));
        // fil d'onboarding : renvoie vers le guide in-game pour l'étape suivante
        out.append(Text.literal("  📘 ").setStyle(Chat.style(0xF2B33D)))
                .append(Text.literal("Étape suivante ▸ /wiki").setStyle(Chat.style(0x8FD8FF)));
        pl.sendMessage(out, false);
        ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.QuestToastPayload(q.name(), q.keys(), q.emeralds()));

        if (q.keys() > 0) Crates.giveKey(pl, q.keys());
        if (q.emeralds() > 0) pl.getInventory().offerOrDrop(new ItemStack(Items.EMERALD, q.emeralds()));
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.4f);

        // XP de battlepass : accomplir un objectif du journal fait progresser le pass
        BattlePass.addXp(pl, 250, "quête " + q.name());
    }

    // ── récompense quotidienne ─────────────────────────────────────────
    private static long today() { return System.currentTimeMillis() / 86_400_000L; }

    /** récompense du jour N (série plafonnée à 7). */
    public static int dailyKeys(int day) { return day >= 7 ? 3 : 1; }

    public static int dailyEmeralds(int day) { return 4 * Math.min(day, 7); }

    private static void claimDaily(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        long t = today();
        if (e.lastClaim == t) { sendData(pl); return; }   // déjà pris — resync
        e.streak = (e.lastClaim == t - 1) ? e.streak + 1 : 1;
        e.lastClaim = t;
        dirty = true;

        int day = Math.min(e.streak, 7);
        int keys = dailyKeys(day), ems = dailyEmeralds(day);
        Crates.giveKey(pl, keys);
        pl.getInventory().offerOrDrop(new ItemStack(Items.EMERALD, ems));
        pl.sendMessage(Text.literal("🎁 ").setStyle(Chat.style(0xF2B33D))
                .append(Text.literal("Récompense du jour ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal("(série ×" + e.streak + ")").setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal("  +" + keys + " clé" + (keys > 1 ? "s" : "")).setStyle(Chat.style(0xFFD060)))
                .append(Text.literal("  +" + ems + " émeraudes").setStyle(Chat.style(0x9BE8A7))), false);
        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.2f);
        BattlePass.addXp(pl, 100 + 20 * e.streak, "connexion quotidienne");
        sendData(pl);
    }

    /** envoie l'état complet du journal (ouvre/rafraîchit l'écran client). */
    public static void sendData(ServerPlayerEntity pl) {
        Entry e = get(pl.getUuid());
        ServerPlayNetworking.send(pl, new LogbookDataPayload(
                e.quests, (int) e.dist, e.depth, e.krakens, e.sharks,
                fishCaught(pl), playTicks(pl), e.streak, e.lastClaim != today(),
                Votes.count(pl.getUuid())));
    }

    // ── persistance JSON dans le dossier du monde ─────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_logbook.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var en : DATA.entrySet()) {
            Entry e = en.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("q", e.quests);
            o.addProperty("d", e.dist);
            o.addProperty("p", e.depth);
            o.addProperty("k", e.krakens);
            o.addProperty("s", e.sharks);
            o.addProperty("st", e.streak);
            o.addProperty("lc", e.lastClaim);
            root.add(en.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception ex) {
            Harbor.LOGGER.error("Sauvegarde journal impossible", ex);
        }
    }

    private static void load() {
        DATA.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var en : root.entrySet()) {
                JsonObject o = en.getValue().getAsJsonObject();
                Entry e = new Entry();
                e.quests = o.get("q").getAsLong();
                e.dist = o.get("d").getAsDouble();
                e.depth = o.get("p").getAsInt();
                e.krakens = o.get("k").getAsInt();
                e.sharks = o.get("s").getAsInt();
                e.streak = o.get("st").getAsInt();
                e.lastClaim = o.get("lc").getAsLong();
                DATA.put(UUID.fromString(en.getKey()), e);
            }
        } catch (Exception ex) {
            Harbor.LOGGER.error("Chargement journal impossible", ex);
        }
    }
}
