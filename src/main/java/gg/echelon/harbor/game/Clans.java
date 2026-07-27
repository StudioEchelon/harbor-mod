package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.ClanActionPayload;
import gg.echelon.harbor.network.ClanUiPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * CLANS — équipages de Harbor.
 * Commandes : /clan (ouvre l'écran) · creer|inviter|rejoindre|quitter|info|classement.
 * 8 membres max, tag affiché dans le chat, points gagnés aux événements de clan.
 * TOUTE la logique (création, invitation, exclusion, promotion) vit ici :
 * l'écran client n'envoie que des intentions, jamais des résultats.
 */
public final class Clans {

    public static final class Clan {
        public String name;
        public UUID leader;
        public final Set<UUID> members = new HashSet<>();
        public final Map<UUID, String> memberNames = new HashMap<>();
        /** contribution cumulée de chaque membre aux événements de clan. */
        public final Map<UUID, Integer> contrib = new HashMap<>();
        public int points;
        public int eventsWon;
        /** epoch secondes de fondation. */
        public long createdAt = System.currentTimeMillis() / 1000L;

        public String tag() { return name.substring(0, Math.min(4, name.length())).toUpperCase(); }
    }

    /** une invitation en attente. */
    private record Invite(UUID target, String targetName, String clanKey, long expiresAt) {}

    /** une victoire d'événement (historique court). */
    public record Won(String eventName, String clanName) {}

    private static final Map<String, Clan> CLANS = new HashMap<>();          // clé = nom lower
    private static final Map<UUID, String> BY_PLAYER = new HashMap<>();
    private static final List<Invite> INVITES = new ArrayList<>();
    private static final Map<UUID, Long> LAST_SEEN = new HashMap<>();        // epoch secondes
    private static final Deque<Won> HISTORY = new ArrayDeque<>();            // 5 dernières victoires
    private static final int MAX_MEMBERS = 8;
    private static final long INVITE_TTL_MS = 5 * 60_000L;
    private static final int MAX_HISTORY = 5;
    private static MinecraftServer server;
    /** une modification attend d'être écrite (flush périodique dans le tick). */
    private static boolean dirty;
    /** signature de la dernière liste de coéquipiers envoyée (dédup réseau). */
    private static final Map<UUID, Integer> LAST_MATES = new HashMap<>();

    private Clans() {}

    /** un joueur qui part ne doit rien retenir : dédup réseau purgée. */
    public static void forget(UUID player) { LAST_MATES.remove(player); }

    public static Clan of(UUID player) {
        String c = BY_PLAYER.get(player);
        return c != null ? CLANS.get(c) : null;
    }

    public static void addPoints(Clan c, int pts) {
        if (c == null) return;
        c.points += pts;
        // PERF : appelé dans les boucles de récompense (ClanEvents, WorldEvents)
        // → une réécriture complète du fichier par participant, dans un tick.
        dirty = true;
    }

    /** crédite la contribution personnelle d'un membre (appelé par ClanEvents). */
    public static void addContribution(UUID player, int pts) {
        Clan c = of(player);
        if (c == null || pts <= 0) return;
        c.contrib.merge(player, pts, Integer::sum);
    }

    /** enregistre une victoire d'événement (podium 1er). */
    public static void recordWin(Clan c, String eventName) {
        if (c == null) return;
        c.eventsWon++;
        HISTORY.addFirst(new Won(eventName, "[" + c.tag() + "] " + c.name));
        while (HISTORY.size() > MAX_HISTORY) HISTORY.removeLast();
        save();
    }

    public static void broadcastToClan(Clan c, Text msg) {
        if (c == null || server == null) return;
        for (UUID id : c.members) {
            ServerPlayerEntity pl = server.getPlayerManager().getPlayer(id);
            if (pl != null) pl.sendMessage(msg, false);
        }
    }

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { stampAllOnline(); save(); });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> {
            LAST_SEEN.put(handler.getPlayer().getUuid(), System.currentTimeMillis() / 1000L);
            forget(handler.getPlayer().getUuid());
            // PERF : réécrire TOUT harbor_clans.json juste pour un horodatage, à
            // chaque déconnexion. Sur un restart ou une coupure réseau, les
            // déconnexions arrivent en rafale → une écriture disque par joueur,
            // sur le thread serveur. SERVER_STOPPING fait déjà stampAllOnline()
            // + save(), donc rien n'est perdu ; on marque simplement dirty.
            dirty = true;
        });

        // ── réseau de l'écran de clan ─────────────────────────────────
        PayloadTypeRegistry.playS2C().register(ClanUiPayload.ID, ClanUiPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(ClanActionPayload.ID, ClanActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ClanActionPayload.ID,
                (payload, ctx) -> ctx.server().execute(() -> action(ctx.player(), payload.op(), payload.arg())));

        // sync des coéquipiers → contour + pseudos à travers les murs côté client
        PayloadTypeRegistry.playS2C().register(
                gg.echelon.harbor.network.ClanMatesPayload.ID,
                gg.echelon.harbor.network.ClanMatesPayload.CODEC);
        Perf.tick("clans", srv -> {
            // flush différé des écritures disque (cf. DISCONNECT / addPoints)
            if (dirty && srv.getOverworld().getTime() % 6000 == 0) { save(); dirty = false; }

            if (srv.getOverworld().getTime() % 60 != 0) return;
            for (var pl : srv.getPlayerManager().getPlayerList()) {
                Clan c = of(pl.getUuid());
                java.util.List<java.util.UUID> mates = new java.util.ArrayList<>();
                if (c != null) {
                    for (java.util.UUID id : c.members) {
                        if (!id.equals(pl.getUuid())) mates.add(id);
                    }
                }
                // PERF : la composition d'un clan ne change QUASIMENT JAMAIS, mais
                // la liste était reconstruite et réémise à chaque joueur toutes les
                // 3 s (y compris une liste vide aux joueurs sans clan). Dédup par
                // signature — même patron que TabList.signature().
                int sig = mates.hashCode();
                Integer prev = LAST_MATES.get(pl.getUuid());
                if (prev != null && prev == sig) continue;
                LAST_MATES.put(pl.getUuid(), sig);
                ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.ClanMatesPayload(mates));
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("clan")
                        .executes(ctx -> openUi(ctx.getSource()))
                        .then(literal("creer").then(argument("nom", StringArgumentType.word())
                                .executes(ctx -> cmd(ctx.getSource(), (byte) 1, StringArgumentType.getString(ctx, "nom")))))
                        .then(literal("inviter").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                .executes(ctx -> cmd(ctx.getSource(), (byte) 2, StringArgumentType.getString(ctx, "joueur")))))
                        .then(literal("rejoindre").executes(ctx -> cmd(ctx.getSource(), (byte) 3, "")))
                        .then(literal("quitter").executes(ctx -> cmd(ctx.getSource(), (byte) 7, "")))
                        .then(literal("info").executes(ctx -> info(ctx.getSource())))
                        .then(literal("classement").executes(ctx -> ranking(ctx.getSource())))));
    }

    private static int openUi(ServerCommandSource src) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        sendUi(pl, true);
        return 1;
    }

    /** pont commande → même logique que l'écran (aucune duplication de règles). */
    private static int cmd(ServerCommandSource src, byte op, String arg) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        String err = apply(pl, op, arg);
        if (err != null) { src.sendError(Text.literal(err)); return 0; }
        return 1;
    }

    // ── point d'entrée réseau ─────────────────────────────────────────
    private static void action(ServerPlayerEntity pl, byte op, String arg) {
        if (pl == null) return;
        String err = apply(pl, op, arg);
        if (err != null) pl.sendMessage(Text.literal("§c⚔ " + err), true);
        sendUi(pl, op == 8);
    }

    /**
     * LE cœur de la sécurité : chaque règle est vérifiée ici, avec l'état
     * serveur, quelle que soit la source (commande ou écran).
     * @return message d'erreur, ou null si l'action a réussi.
     */
    private static String apply(ServerPlayerEntity pl, byte op, String arg) {
        purgeInvites();
        return switch (op) {
            case 1 -> doCreate(pl, arg);
            case 2 -> doInvite(pl, arg);
            case 3 -> doAccept(pl, arg);
            case 4 -> doRefuse(pl, arg);
            case 5 -> doKick(pl, arg);
            case 6 -> doPromote(pl, arg);
            case 7 -> doLeave(pl);
            default -> null;   // 0 rafraîchir, 8 ouvrir : lecture seule
        };
    }

    // ── actions ───────────────────────────────────────────────────────
    private static String doCreate(ServerPlayerEntity pl, String name) {
        if (BY_PLAYER.containsKey(pl.getUuid())) return "Tu as déjà un clan (quitte-le d'abord).";
        name = name.trim();
        if (name.length() < 3 || name.length() > 16) return "Nom invalide (3-16 caractères).";
        if (!name.matches("[A-Za-z0-9_-]+")) return "Lettres, chiffres, _ et - seulement.";
        if (CLANS.containsKey(name.toLowerCase())) return "Ce nom est déjà pris.";
        Clan c = new Clan();
        c.name = name;
        c.leader = pl.getUuid();
        c.members.add(pl.getUuid());
        c.memberNames.put(pl.getUuid(), pl.getGameProfile().getName());
        c.createdAt = System.currentTimeMillis() / 1000L;
        CLANS.put(name.toLowerCase(), c);
        BY_PLAYER.put(pl.getUuid(), name.toLowerCase());
        save();
        pl.sendMessage(Text.literal("§b⚔ Clan §f[" + c.tag() + "] " + c.name + "§b fondé !"), false);
        return null;
    }

    private static String doInvite(ServerPlayerEntity pl, String playerName) {
        Clan c = of(pl.getUuid());
        if (c == null) return "Tu n'as pas de clan.";
        if (!c.leader.equals(pl.getUuid())) return "Seul le capitaine invite.";
        if (c.members.size() >= MAX_MEMBERS) return "Équipage complet (" + MAX_MEMBERS + ").";
        ServerPlayerEntity target = pl.getServer().getPlayerManager().getPlayer(playerName);
        if (target == null) return "Joueur introuvable (il doit être en ligne).";
        if (target.getUuid().equals(pl.getUuid())) return "Tu ne peux pas t'inviter toi-même.";
        if (c.members.contains(target.getUuid())) return "Il est déjà à bord.";
        if (of(target.getUuid()) != null) return target.getGameProfile().getName() + " est déjà dans un clan.";
        String key = c.name.toLowerCase();
        for (Invite i : INVITES) {
            if (i.target.equals(target.getUuid()) && i.clanKey.equals(key)) return "Invitation déjà envoyée.";
        }
        INVITES.add(new Invite(target.getUuid(), target.getGameProfile().getName(), key,
                System.currentTimeMillis() + INVITE_TTL_MS));
        target.sendMessage(Text.literal("§b⚔ [" + c.tag() + "] " + c.name
                + "§f t'invite à bord ! §a/clan§f pour répondre."), false);
        pl.sendMessage(Text.literal("§7Invitation envoyée à " + target.getGameProfile().getName() + "."), false);
        return null;
    }

    /** clanName vide = accepte la première invitation en attente (compat /clan rejoindre). */
    private static String doAccept(ServerPlayerEntity pl, String clanName) {
        if (BY_PLAYER.containsKey(pl.getUuid())) return "Quitte ton clan d'abord.";
        Invite inv = findInvite(pl.getUuid(), clanName);
        if (inv == null) return "Aucune invitation en attente.";
        Clan c = CLANS.get(inv.clanKey);
        INVITES.remove(inv);
        if (c == null) return "Ce clan n'existe plus.";
        if (c.members.size() >= MAX_MEMBERS) return "Équipage complet.";
        c.members.add(pl.getUuid());
        c.memberNames.put(pl.getUuid(), pl.getGameProfile().getName());
        BY_PLAYER.put(pl.getUuid(), inv.clanKey);
        INVITES.removeIf(i -> i.target.equals(pl.getUuid()));   // les autres invitations tombent
        save();
        broadcastToClan(c, Text.literal("§a⚔ " + pl.getGameProfile().getName() + " rejoint l'équipage !"));
        return null;
    }

    private static String doRefuse(ServerPlayerEntity pl, String clanName) {
        Invite inv = findInvite(pl.getUuid(), clanName);
        if (inv == null) return "Aucune invitation en attente.";
        INVITES.remove(inv);
        pl.sendMessage(Text.literal("§7Invitation déclinée."), false);
        return null;
    }

    private static String doKick(ServerPlayerEntity pl, String targetName) {
        Clan c = of(pl.getUuid());
        if (c == null) return "Tu n'as pas de clan.";
        if (!c.leader.equals(pl.getUuid())) return "Seul le capitaine exclut.";
        UUID target = byName(c, targetName);
        if (target == null) return "Ce membre n'est pas dans ton équipage.";
        if (target.equals(pl.getUuid())) return "Le capitaine ne peut pas s'exclure (promeus puis quitte).";
        remove(c, target);
        save();
        broadcastToClan(c, Text.literal("§c⚔ " + targetName + " a été débarqué."));
        ServerPlayerEntity t = pl.getServer().getPlayerManager().getPlayer(target);
        if (t != null) t.sendMessage(Text.literal("§c⚔ Tu as été débarqué de " + c.name + "."), false);
        return null;
    }

    private static String doPromote(ServerPlayerEntity pl, String targetName) {
        Clan c = of(pl.getUuid());
        if (c == null) return "Tu n'as pas de clan.";
        if (!c.leader.equals(pl.getUuid())) return "Seul le capitaine promeut.";
        UUID target = byName(c, targetName);
        if (target == null) return "Ce membre n'est pas dans ton équipage.";
        if (target.equals(c.leader)) return "Il est déjà capitaine.";
        c.leader = target;
        save();
        broadcastToClan(c, Text.literal("§6☠ " + c.memberNames.get(target) + " prend la barre — nouveau capitaine !"));
        return null;
    }

    private static String doLeave(ServerPlayerEntity pl) {
        Clan c = of(pl.getUuid());
        if (c == null) return "Tu n'as pas de clan.";
        boolean wasLeader = c.leader.equals(pl.getUuid());
        String who = pl.getGameProfile().getName();
        remove(c, pl.getUuid());
        if (c.members.isEmpty()) {
            CLANS.remove(c.name.toLowerCase());
            pl.sendMessage(Text.literal("§7Le clan " + c.name + " est dissous."), false);
        } else {
            if (wasLeader) {
                c.leader = c.members.iterator().next();
                broadcastToClan(c, Text.literal("§6☠ " + c.memberNames.get(c.leader) + " prend la barre."));
            }
            broadcastToClan(c, Text.literal("§7" + who + " a quitté l'équipage."));
        }
        save();
        pl.sendMessage(Text.literal("§7Tu as quitté le clan."), false);
        return null;
    }

    private static void remove(Clan c, UUID id) {
        c.members.remove(id);
        c.memberNames.remove(id);
        c.contrib.remove(id);
        BY_PLAYER.remove(id);
    }

    private static UUID byName(Clan c, String name) {
        for (var e : c.memberNames.entrySet()) {
            if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    private static Invite findInvite(UUID player, String clanName) {
        String key = clanName == null ? "" : clanName.toLowerCase();
        for (Invite i : INVITES) {
            if (!i.target.equals(player)) continue;
            if (key.isEmpty() || i.clanKey.equals(key)) return i;
        }
        return null;
    }

    private static void purgeInvites() {
        long now = System.currentTimeMillis();
        for (Iterator<Invite> it = INVITES.iterator(); it.hasNext(); ) {
            Invite i = it.next();
            if (i.expiresAt < now || !CLANS.containsKey(i.clanKey)) it.remove();
        }
    }

    // ── état complet → client ─────────────────────────────────────────
    private static void sendUi(ServerPlayerEntity pl, boolean open) {
        purgeInvites();
        Clan c = of(pl.getUuid());
        long nowSec = System.currentTimeMillis() / 1000L;

        List<ClanUiPayload.Member> members = new ArrayList<>();
        List<String> sent = new ArrayList<>();
        if (c != null) {
            for (UUID id : c.members) {
                boolean online = pl.getServer().getPlayerManager().getPlayer(id) != null;
                members.add(new ClanUiPayload.Member(id, c.memberNames.getOrDefault(id, "?"),
                        id.equals(c.leader), online,
                        online ? nowSec : LAST_SEEN.getOrDefault(id, 0L),
                        c.contrib.getOrDefault(id, 0)));
            }
            members.sort(Comparator.<ClanUiPayload.Member>comparingInt(m -> m.captain() ? 0 : 1)
                    .thenComparingInt(m -> m.online() ? 0 : 1)
                    .thenComparing(m -> -m.contribution()));
            String key = c.name.toLowerCase();
            for (Invite i : INVITES) if (i.clanKey.equals(key)) sent.add(i.targetName);
        }

        List<ClanUiPayload.Offer> offers = new ArrayList<>();
        if (c == null) {
            for (Invite i : INVITES) {
                if (!i.target.equals(pl.getUuid())) continue;
                Clan o = CLANS.get(i.clanKey);
                if (o != null) offers.add(new ClanUiPayload.Offer(o.name, o.tag(), o.points, o.members.size()));
            }
        }

        List<Clan> sorted = new ArrayList<>(CLANS.values());
        sorted.sort((a, b) -> b.points - a.points);
        List<ClanUiPayload.Rank> ranking = new ArrayList<>();
        for (int i = 0; i < Math.min(24, sorted.size()); i++) {
            Clan r = sorted.get(i);
            ranking.add(new ClanUiPayload.Rank(r.name, r.tag(), r.points, r.members.size(), r == c));
        }

        // événement en cours : on LIT ClanEvents, on ne duplique rien
        byte evId = (byte) ClanEvents.currentType();
        int left = 0, total = 0, myScore = 0;
        List<ClanUiPayload.Score> top = new ArrayList<>();
        if (evId >= 0) {
            left = ClanEvents.secondsLeft(pl.getServer());
            total = ClanEvents.duration(evId);
            var evRank = ClanEvents.clanRanking();
            for (int i = 0; i < Math.min(3, evRank.size()); i++) {
                var e = evRank.get(i);
                top.add(new ClanUiPayload.Score("[" + e.getKey().tag() + "] " + e.getKey().name, e.getValue()));
            }
            for (var e : evRank) if (e.getKey() == c) myScore = e.getValue();
        }

        List<ClanUiPayload.Won> history = new ArrayList<>();
        for (Won w : HISTORY) history.add(new ClanUiPayload.Won(w.eventName(), w.clanName()));

        ServerPlayNetworking.send(pl, new ClanUiPayload(open,
                c != null, c != null ? c.name : "", c != null ? c.tag() : "",
                c != null ? c.points : 0, c != null ? c.createdAt : 0L,
                c != null ? c.eventsWon : 0, c != null && c.leader.equals(pl.getUuid()),
                members, sent, offers, ranking, evId, left, total, myScore, top, history));
    }

    // ── commandes de lecture (inchangées) ─────────────────────────────
    private static int info(ServerCommandSource src) {
        ServerPlayerEntity pl = src.getPlayer();
        Clan c = pl != null ? of(pl.getUuid()) : null;
        if (c == null) { src.sendError(Text.literal("Tu n'as pas de clan. /clan creer <nom>")); return 0; }
        src.sendFeedback(() -> Text.literal("§b⚔ [" + c.tag() + "] " + c.name + " §7— " + c.points
                + " pts — " + c.members.size() + "/" + MAX_MEMBERS), false);
        StringBuilder sb = new StringBuilder("§7Équipage : ");
        for (var e : c.memberNames.entrySet()) {
            sb.append(e.getKey().equals(c.leader) ? "§6☠ " : "§f").append(e.getValue()).append("§7, ");
        }
        String line = sb.substring(0, sb.length() - 2);
        src.sendFeedback(() -> Text.literal(line), false);
        return 1;
    }

    private static int ranking(ServerCommandSource src) {
        List<Clan> sorted = new ArrayList<>(CLANS.values());
        sorted.sort((a, b) -> b.points - a.points);
        src.sendFeedback(() -> Text.literal("§6⚓ CLASSEMENT DES ÉQUIPAGES"), false);
        for (int i = 0; i < Math.min(10, sorted.size()); i++) {
            Clan c = sorted.get(i);
            final String line = "§f" + (i + 1) + ". §b[" + c.tag() + "] " + c.name + " §7— §6" + c.points + " pts";
            src.sendFeedback(() -> Text.literal(line), false);
        }
        if (sorted.isEmpty()) src.sendFeedback(() -> Text.literal("§7Aucun clan. /clan creer <nom>"), false);
        return 1;
    }

    // ── persistance ───────────────────────────────────────────────────
    private static Path file() { return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_clans.json"); }

    private static void stampAllOnline() {
        if (server == null) return;
        long now = System.currentTimeMillis() / 1000L;
        for (var pl : server.getPlayerManager().getPlayerList()) LAST_SEEN.put(pl.getUuid(), now);
    }

    private static void save() {
        if (server == null) return;
        try {
            JsonArray arr = new JsonArray();
            for (Clan c : CLANS.values()) {
                JsonObject o = new JsonObject();
                o.addProperty("name", c.name);
                o.addProperty("leader", c.leader.toString());
                o.addProperty("points", c.points);
                o.addProperty("createdAt", c.createdAt);
                o.addProperty("eventsWon", c.eventsWon);
                JsonObject mem = new JsonObject();
                for (var e : c.memberNames.entrySet()) mem.addProperty(e.getKey().toString(), e.getValue());
                o.add("members", mem);
                JsonObject con = new JsonObject();
                for (var e : c.contrib.entrySet()) con.addProperty(e.getKey().toString(), e.getValue());
                o.add("contrib", con);
                arr.add(o);
            }
            JsonObject seen = new JsonObject();
            for (var e : LAST_SEEN.entrySet()) seen.addProperty(e.getKey().toString(), e.getValue());
            JsonArray hist = new JsonArray();
            for (Won w : HISTORY) {
                JsonObject h = new JsonObject();
                h.addProperty("event", w.eventName());
                h.addProperty("clan", w.clanName());
                hist.add(h);
            }
            JsonObject root = new JsonObject();
            root.add("clans", arr);
            root.add("lastSeen", seen);
            root.add("history", hist);
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde clans impossible", e);
        }
    }

    private static void load() {
        CLANS.clear();
        BY_PLAYER.clear();
        LAST_SEEN.clear();
        HISTORY.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var el : root.getAsJsonArray("clans")) {
                JsonObject o = el.getAsJsonObject();
                Clan c = new Clan();
                c.name = o.get("name").getAsString();
                c.leader = UUID.fromString(o.get("leader").getAsString());
                c.points = o.get("points").getAsInt();
                if (o.has("createdAt")) c.createdAt = o.get("createdAt").getAsLong();
                if (o.has("eventsWon")) c.eventsWon = o.get("eventsWon").getAsInt();
                JsonObject mem = o.getAsJsonObject("members");
                for (String k : mem.keySet()) {
                    UUID id = UUID.fromString(k);
                    c.members.add(id);
                    c.memberNames.put(id, mem.get(k).getAsString());
                    BY_PLAYER.put(id, c.name.toLowerCase());
                }
                if (o.has("contrib")) {
                    JsonObject con = o.getAsJsonObject("contrib");
                    for (String k : con.keySet()) c.contrib.put(UUID.fromString(k), con.get(k).getAsInt());
                }
                if (!c.members.contains(c.leader) && !c.members.isEmpty()) c.leader = c.members.iterator().next();
                CLANS.put(c.name.toLowerCase(), c);
            }
            if (root.has("lastSeen")) {
                JsonObject seen = root.getAsJsonObject("lastSeen");
                for (String k : seen.keySet()) LAST_SEEN.put(UUID.fromString(k), seen.get(k).getAsLong());
            }
            if (root.has("history")) {
                for (var el : root.getAsJsonArray("history")) {
                    JsonObject h = el.getAsJsonObject();
                    HISTORY.addLast(new Won(h.get("event").getAsString(), h.get("clan").getAsString()));
                }
            }
            Harbor.LOGGER.info("Harbor — {} clan(s).", CLANS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement clans impossible", e);
        }
    }
}
