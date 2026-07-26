package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.BotEntity;
import gg.echelon.harbor.game.perms.Perms;
import gg.echelon.harbor.game.perms.PermNodes;
import gg.echelon.harbor.mixin.PlayerListS2CPacketAccessor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.world.GameMode;
import net.minecraft.world.Heightmap;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * FAUX JOUEURS (bots) — anime le serveur quand il est vide sans tricher sur le
 * gameplay. Chaque bot :
 *
 * <ul>
 *   <li>apparaît dans le TAB + le compteur de joueurs (paquets vanilla
 *       {@link PlayerListS2CPacket} / {@link PlayerRemoveS2CPacket}) avec le
 *       skin Mojang d'un vrai pseudo du pool ;</li>
 *   <li>possède un corps visible ({@link BotEntity}) ancré près du spawn qui
 *       bougeote et regarde les joueurs, sans jamais voiler ni combattre ;</li>
 *   <li>arrive / repart selon un planning espacé (messages « a rejoint / a
 *       quitté la partie ») pour tendre vers un effectif cible ;</li>
 *   <li>répond au chat par des lignes canned (déclencheurs salut/serveur/voile…)
 *       avec délai humain + fautes légères, et papote rarement tout seul.</li>
 * </ul>
 *
 * <p>Aucune IA : tout est scripté. Le staff pilote via {@code /bots}
 * (permission {@link PermNodes#BOTS_ADMIN}). LIMITE connue : le compteur de la
 * liste des serveurs (ping externe, ServerMetadata) n'est PAS gonflé — seuls le
 * TAB et le compteur en jeu le sont.
 */
public final class Bots {

    private Bots() {}

    // ── POOL de pseudos crédibles FR/gamers (skins Mojang récupérés via ceux-ci ;
    //    repli skin par défaut si le pseudo n'existe pas). Volontairement banals :
    //    aucun nom qui « sonne bot/PNJ ». ~20 entrées variées. ────────────────
    private static final String[] POOL = {
            "Theo_", "lucas59", "xNoah", "Maevaa", "ktm_rider",
            "Enzo_pvp", "Lea__", "gabriel_", "Nathan_92", "yuki_chan",
            "MatteoZ", "clarakz", "Tom_ll", "sofiane_", "Jules_",
            "axelblt", "Manon_x", "raphh", "kev1n", "InesM"
    };

    // ── ÉTATS de présence par bot ────────────────────────────────────────────
    private static final int IDLE = 0, WANDER = 1, GO_SPAWN = 2, AFK = 3;

    // ── réglages (session : non persistés — voir limite) ─────────────────────
    private static boolean enabled = true;
    private static int targetCount = 8;              // 6..12 validé
    private static final int MIN_TARGET = 0, MAX_TARGET = 12;

    private static MinecraftServer server;
    private static final Random RNG = new Random();

    /** profils résolus (skin/UUID) — remplis en tâche de fond au démarrage. */
    private static final Map<String, Profile> PROFILES = new ConcurrentHashMap<>();

    /** bots actuellement « en ligne ». */
    private static final Map<String, Active> ONLINE = new HashMap<>();

    /** tâches différées (réponses chat à délai humain, départs planifiés…). */
    private static final List<Task> TASKS = new ArrayList<>();

    /** UUID connus comme appartenant à des bots (pour exclure du « meilleur vrai joueur »). */
    private static final java.util.Set<UUID> BOT_UUIDS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static long nextArrivalTick = 0;   // planning arrivées/départs espacé
    private static long nextChatterTick = 0;   // papotage spontané entre bots
    private static long nextMarketTick = 0;    // dépôt d'annonces HDV occasionnel
    private static long nextCoinzTick = 0;     // montée lente des soldes CoinZ (baltop)

    // ── réglages BALTOP (les bots grimpent mais JAMAIS n°1) ──────────────────
    private static final long COINZ_CAP = 5000;    // plafond dur d'un solde bot
    private static final long COINZ_MARGIN = 250;  // reste au moins ça sous le n°1 réel

    private record Profile(String name, UUID uuid, GameProfile game, boolean slim) {}

    private static final class Active {
        final Profile profile;
        final int rankIdx;
        BotEntity entity;
        long chatCooldownUntil = 0;   // anti-spam par bot
        int state = IDLE;             // IDLE / WANDER / GO_SPAWN / AFK
        long nextStateTick = 0;       // quand reconsidérer l'état (transitions douces)
        Active(Profile p, int rankIdx) { this.profile = p; this.rankIdx = rankIdx; }
    }

    /** libellé court d'un état (pour /bots where). */
    private static String stateLabel(int s) {
        return switch (s) {
            case WANDER -> "balade";
            case GO_SPAWN -> "→spawn";
            case AFK -> "afk";
            default -> "idle";
        };
    }

    private record Task(long tick, Runnable run) {}

    // ─────────────────────────────────────────────────────────────────────────
    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(srv -> {
            server = srv;
            long t = srv.getOverworld().getTime();
            nextArrivalTick = t + 100;
            nextChatterTick = t + 1200;
            nextMarketTick = t + 2400 + RNG.nextInt(3600);
            nextCoinzTick = t + 800;
            // identités bots connues d'avance (UUID hors-ligne déterministe) : sert au
            // baltop (exclusion du « meilleur vrai joueur ») et à l'affichage du pseudo.
            for (String name : POOL) {
                Profile f = fallbackProfile(name);
                BOT_UUIDS.add(f.uuid());
                CoinZ.registerAlias(f.uuid(), f.name());
            }
            resolveProfilesAsync();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(srv -> {
            ONLINE.clear();
            TASKS.clear();
            server = null;
        });

        // un vrai joueur se connecte → il doit voir les bots déjà présents (TAB).
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            for (Active a : ONLINE.values()) {
                handler.player.networkHandler.sendPacket(addPacket(a));
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(Bots::tick);

        registerCommand();
    }

    // ── PLANNING + TÂCHES ────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        long now = srv.getOverworld().getTime();

        // tâches différées (réponses chat, etc.)
        if (!TASKS.isEmpty()) {
            var it = TASKS.iterator();
            while (it.hasNext()) {
                Task t = it.next();
                if (now >= t.tick()) {
                    try { t.run().run(); } catch (Exception ignored) {}
                    it.remove();
                }
            }
        }

        if (!enabled) { if (!ONLINE.isEmpty()) despawnAll(); return; }

        // arrivées / départs espacés pour tendre vers l'effectif cible
        if (now >= nextArrivalTick) {
            nextArrivalTick = now + 300 + RNG.nextInt(900);   // 15..60 s entre deux événements
            int online = ONLINE.size();
            if (online < targetCount) spawnOne();
            else if (online > targetCount) despawnOne();
            else if (RNG.nextInt(4) == 0) {                   // léger turnover naturel
                despawnOne();
                nextArrivalTick = now + 100 + RNG.nextInt(200);
            }
        }

        // papotage spontané rare entre bots (fréquence réduite : 5..9 min)
        if (now >= nextChatterTick) {
            nextChatterTick = now + 6000 + RNG.nextInt(4800);
            spontaneousChatter();
        }

        // DÉPLACEMENT/PRÉSENCE : réévaluation légère des états, 1×/s (perf)
        if (now % 20 == 0 && !ONLINE.isEmpty()) updateBehaviors(now);

        // HDV : dépôt d'annonce occasionnel au nom d'un bot
        if (now >= nextMarketTick) {
            nextMarketTick = now + 3600 + RNG.nextInt(4800);   // 3..7 min
            maybeMarketPost();
        }

        // BALTOP : montée lente et plafonnée des soldes CoinZ des bots
        if (now >= nextCoinzTick) {
            nextCoinzTick = now + 1200 + RNG.nextInt(1200);    // 60..120 s
            growBotBalances();
        }

        // vie discrète : un bot au hasard fait un petit geste (emote main)
        if (now % 40 == 0 && !ONLINE.isEmpty() && RNG.nextInt(6) == 0) {
            Active a = randomOnline();
            if (a != null && a.entity != null && a.entity.isAlive()) {
                a.entity.swingHand(net.minecraft.util.Hand.MAIN_HAND);
            }
        }
    }

    // ── DÉPLACEMENT / PRÉSENCE : machine à états par bot ──────────────────────
    /**
     * Réévalue l'état de chaque bot dont la minuterie est échue et lui assigne
     * une nouvelle cible. Léger (appelé 1×/s) : aucun pathfinding, la marche
     * elle-même est gérée par {@link BotEntity} (velocity lente vers la cible).
     */
    private static void updateBehaviors(long now) {
        var spawn = spawnCenter();
        for (Active a : ONLINE.values()) {
            BotEntity e = a.entity;
            if (e == null || !e.isAlive()) continue;
            if (now < a.nextStateTick) continue;
            chooseState(a, now, spawn);
        }
    }

    private static void chooseState(Active a, long now, net.minecraft.util.math.BlockPos spawn) {
        BotEntity e = a.entity;
        int r = RNG.nextInt(100);
        if (r < 38) {                         // WANDER : petite balade dans la zone
            a.state = WANDER;
            double ang = RNG.nextDouble() * Math.PI * 2;
            double rad = 3 + RNG.nextDouble() * 15;      // rayon 3..18 autour du spawn
            e.walkTo(spawn.getX() + 0.5 + Math.cos(ang) * rad,
                     spawn.getZ() + 0.5 + Math.sin(ang) * rad);
            a.nextStateTick = now + 120 + RNG.nextInt(220);   // 6..17 s
        } else if (r < 64) {                  // IDLE : reste sur place (micro-pas)
            a.state = IDLE;
            e.setAfk(false);
            e.walkTo(e.getX() + (RNG.nextDouble() - 0.5) * 2.0,
                     e.getZ() + (RNG.nextDouble() - 0.5) * 2.0);
            a.nextStateTick = now + 160 + RNG.nextInt(240);   // 8..20 s
        } else if (r < 84) {                  // GO_SPAWN : va traîner vers le ponton
            a.state = GO_SPAWN;
            e.walkTo(spawn.getX() + 0.5 + (RNG.nextDouble() - 0.5) * 5,
                     spawn.getZ() + 0.5 + (RNG.nextDouble() - 0.5) * 5);
            a.nextStateTick = now + 300 + RNG.nextInt(500);   // 15..40 s
        } else {                              // AFK : planté un bon moment
            a.state = AFK;
            e.setAfk(true);
            a.nextStateTick = now + 600 + RNG.nextInt(1200);  // 30..90 s
        }
    }

    private static net.minecraft.util.math.BlockPos spawnCenter() {
        return Spawn.SPAWN_POS != null ? Spawn.SPAWN_POS : new net.minecraft.util.math.BlockPos(0, 67, 0);
    }

    // ── HDV : dépôt d'annonce plausible au nom d'un bot ───────────────────────
    private static void maybeMarketPost() {
        if (server == null || ONLINE.isEmpty() || Market.CATALOG.isEmpty()) return;
        Active a = randomOnline();
        if (a == null) return;
        int idx = RNG.nextInt(Market.CATALOG.size());
        Market.Entry e = Market.CATALOG.get(idx);
        net.minecraft.item.ItemStack stack = e.stack().copy();
        // prix cohérent : autour du prix boutique courant, ±20 %
        int base = Market.price(server.getOverworld(), idx);
        int price = Math.max(1, Math.round(base * (0.85f + RNG.nextFloat() * 0.35f)));
        Market.publishAsBot(a.profile.uuid(), a.profile.name(), stack, price);
    }

    // ── BALTOP : soldes CoinZ des bots (montée lente, cap anti-n°1) ───────────
    private static void growBotBalances() {
        if (ONLINE.isEmpty()) return;
        long best = bestRealBalance();
        long cap = Math.max(0, Math.min(COINZ_CAP, best - COINZ_MARGIN));
        for (Active a : ONLINE.values()) {
            UUID id = a.profile.uuid();
            long cur = CoinZ.balance(id);
            long grown = cur + 10 + RNG.nextInt(60);
            if (grown > cap) grown = cap;
            if (grown != cur) CoinZ.set(id, grown);
        }
    }

    /** solde du MEILLEUR vrai joueur (bots exclus), 0 si aucun. */
    private static long bestRealBalance() {
        for (Object[] row : CoinZ.top(64)) {
            UUID id = (UUID) row[0];
            if (!BOT_UUIDS.contains(id)) return (Long) row[2];
        }
        return 0;
    }

    public static boolean isBot(UUID id) { return id != null && BOT_UUIDS.contains(id); }

    // ── SPAWN / DESPAWN d'un bot ─────────────────────────────────────────────
    private static void spawnOne() {
        if (server == null) return;
        // choisit un pseudo du pool pas déjà en ligne, dont le profil est prêt
        List<String> free = new ArrayList<>();
        for (String n : POOL) if (!ONLINE.containsKey(n)) free.add(n);
        if (free.isEmpty()) return;
        // priorité aux profils déjà résolus (skin dispo)
        String pick = null;
        for (int i = 0; i < 6 && pick == null; i++) {
            String cand = free.get(RNG.nextInt(free.size()));
            if (PROFILES.containsKey(cand)) pick = cand;
        }
        if (pick == null) pick = free.get(RNG.nextInt(free.size()));

        Profile p = PROFILES.computeIfAbsent(pick, Bots::fallbackProfile);
        int rankIdx = 1 + RNG.nextInt(Math.min(6, Ranks.RANKS.length));   // matelot..capitaine
        Active a = new Active(p, rankIdx);

        ServerWorld world = server.getOverworld();
        var spawn = Spawn.SPAWN_POS != null ? Spawn.SPAWN_POS : new net.minecraft.util.math.BlockPos(0, 67, 0);
        double ox = spawn.getX() + (RNG.nextDouble() - 0.5) * 22;
        double oz = spawn.getZ() + (RNG.nextDouble() - 0.5) * 22;
        int top = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, (int) ox, (int) oz);
        double oy = Math.max(spawn.getY(), top);

        BotEntity bot = new BotEntity(Harbor.BOT, world);
        bot.setPosition(ox + 0.5, oy, oz + 0.5);
        bot.setYaw(RNG.nextFloat() * 360f);
        bot.setBotName(p.name());
        bot.setSlim(p.slim());
        bot.setNoGravity(true);        // planté à la surface, ne coule pas
        // zone autorisée = quartier du spawn ; ne s'en éloigne jamais (leash).
        bot.setZone(spawn.getX() + 0.5, oy, spawn.getZ() + 0.5, 24.0);
        world.spawnEntity(bot);
        a.entity = bot;
        a.nextStateTick = 0;           // choisira un état au prochain updateBehaviors

        // identité connue (baltop / affichage pseudo hors-usercache)
        BOT_UUIDS.add(p.uuid());
        CoinZ.registerAlias(p.uuid(), p.name());

        ONLINE.put(p.name(), a);

        // TAB + compteur : ADD_PLAYER à tout le monde
        PlayerListS2CPacket pkt = addPacket(a);
        for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
            pl.networkHandler.sendPacket(pkt);
        }
        // message « a rejoint la partie » (format vanilla, localisé côté client)
        server.getPlayerManager().broadcast(
                Text.translatable("multiplayer.player.joined", p.name()).formatted(Formatting.YELLOW), false);
    }

    private static void despawnOne() {
        if (ONLINE.isEmpty()) return;
        Active a = randomOnline();
        if (a != null) removeBot(a);
    }

    private static void despawnAll() {
        for (Active a : new ArrayList<>(ONLINE.values())) removeBot(a);
    }

    private static void removeBot(Active a) {
        ONLINE.remove(a.profile.name());
        if (a.entity != null) a.entity.discard();
        if (server != null) {
            PlayerRemoveS2CPacket rem = new PlayerRemoveS2CPacket(List.of(a.profile.uuid()));
            for (ServerPlayerEntity pl : server.getPlayerManager().getPlayerList()) {
                pl.networkHandler.sendPacket(rem);
            }
            server.getPlayerManager().broadcast(
                    Text.translatable("multiplayer.player.left", a.profile.name()).formatted(Formatting.YELLOW), false);
        }
    }

    private static Active randomOnline() {
        if (ONLINE.isEmpty()) return null;
        List<Active> l = new ArrayList<>(ONLINE.values());
        return l.get(RNG.nextInt(l.size()));
    }

    /** construit le paquet ADD_PLAYER pour un bot (via l'accessor mixin). */
    private static PlayerListS2CPacket addPacket(Active a) {
        PlayerListS2CPacket pkt = new PlayerListS2CPacket(
                EnumSet.noneOf(PlayerListS2CPacket.Action.class), List.of());
        PlayerListS2CPacket.Entry entry = new PlayerListS2CPacket.Entry(
                a.profile.uuid(), a.profile.game(), true,
                20 + RNG.nextInt(60),          // latence crédible 20..80 ms
                GameMode.SURVIVAL, null, null);
        PlayerListS2CPacketAccessor acc = (PlayerListS2CPacketAccessor) (Object) pkt;
        acc.harbor$setActions(EnumSet.of(
                PlayerListS2CPacket.Action.ADD_PLAYER,
                PlayerListS2CPacket.Action.UPDATE_LISTED,
                PlayerListS2CPacket.Action.UPDATE_LATENCY));
        acc.harbor$setEntries(List.of(entry));
        return pkt;
    }

    // ── CHAT : déclencheurs + réponses canned ────────────────────────────────
    /** appelé par {@link Chat} quand un vrai joueur parle en GLOBAL. */
    public static void onPlayerChat(ServerPlayerEntity sender, String msg) {
        if (!enabled || server == null || ONLINE.isEmpty()) return;
        if (sender != null && ONLINE.containsKey(sender.getGameProfile().getName())) return;   // pas un bot

        String low = msg.toLowerCase();
        String[] replies = matchTrigger(low);
        if (replies == null) return;

        // un seul bot répond, RAREMENT (les bots « sont là sans plus »)
        if (RNG.nextInt(100) >= 28) return;   // ~28 % de chance de réagir
        long now = server.getOverworld().getTime();
        Active a = pickResponder(now);
        if (a == null) return;
        a.chatCooldownUntil = now + 400;      // 20 s d'anti-spam pour ce bot

        String line = maybeTypo(replies[RNG.nextInt(replies.length)]);
        long delay = 20 + RNG.nextInt(60);    // 1..4 s de « frappe »
        schedule(now + delay, () -> {
            if (ONLINE.containsKey(a.profile.name())) {
                Chat.broadcastAsBot(server, a.profile.name(), a.rankIdx, line);
            }
        });
    }

    private static Active pickResponder(long now) {
        List<Active> ready = new ArrayList<>();
        for (Active a : ONLINE.values()) if (now >= a.chatCooldownUntil) ready.add(a);
        if (ready.isEmpty()) return null;
        return ready.get(RNG.nextInt(ready.size()));
    }

    /** retourne un jeu de réponses possibles selon le déclencheur, ou null. */
    private static String[] matchTrigger(String low) {
        if (containsAny(low, "salut", "bonjour", "bonsoir", "hello", "coucou", "yo ", "wesh", "cc")) {
            return new String[]{
                    "salut !", "yo", "hello ", "coucou ça va ?", "salut l'équipage",
                    "wesh", "bonsoir", "hey salut"};
        }
        if (low.contains("quelqu'un") || low.contains("quelqun") || low.contains("y a quelqu")
                || low.contains("il y a du monde")) {
            return new String[]{
                    "ouais je suis là", "présent", "yep on est quelques uns",
                    "je pêche au spawn", "moi je suis la"};
        }
        if (low.contains("comment") && (low.contains("voil") || low.contains("navig") || low.contains("bateau")
                || low.contains("radeau"))) {
            return new String[]{
                    "faut construire une voile puis clic droit sur la barre",
                    "clic droit sur le gouvernail et t'avances",
                    "tu poses une voile sur ton radeau, ça capte le vent",
                    "hisse la voile et tiens la barre, c'est parti"};
        }
        if (low.contains("c'est quoi") && (low.contains("serveur") || low.contains("le jeu") || low.contains("harbor"))
                || low.contains("cest quoi le serveur")) {
            return new String[]{
                    "Harbor, un serveur survie sur l'océan façon Raft",
                    "c'est du raft géant en pleine mer, super fun",
                    "un serveur naval, tu construis ton radeau et t'explores"};
        }
        if (containsAny(low, "comment on", "comment je", "comment faire", "aide", "help", "besoin d'aide")) {
            return new String[]{
                    "t'as besoin d'aide sur quoi ?", "demande, on est là",
                    "tape /hub y a tout", "regarde le codex en jeu"};
        }
        if (containsAny(low, "ip", "adresse", "comment rejoindre", "reco", "invite")) {
            return new String[]{"c'est play.harbor je crois", "check le discord pour l'ip"};
        }
        return null;
    }

    /** papotage spontané rare : un ou deux bots échangent une banalité. */
    private static void spontaneousChatter() {
        if (ONLINE.size() < 2) return;
        // lignes courtes, crédibles, sans excès (jamais de spam)
        String[] lines = {
                "je farm un peu", "bon spot de pêche au nord", "je bosse sur mon radeau",
                "faut que je trouve du fer", "pause 5 min", "gg",
                "quelqu'un fait le donjon ?", "je repasse au spawn"};
        Active a = randomOnline();
        if (a == null) return;
        long now = server.getOverworld().getTime();
        schedule(now + 10, () -> {
            if (ONLINE.containsKey(a.profile.name()))
                Chat.broadcastAsBot(server, a.profile.name(), a.rankIdx, maybeTypo(lines[RNG.nextInt(lines.length)]));
        });
        // rarement, un second bot glisse une réaction brève
        if (RNG.nextInt(4) == 0) {
            Active b = randomOnline();
            if (b != null && b != a) {
                String[] echo = {"ah ouais ?", "carrément", "gg", "je te suis", "ok"};
                schedule(now + 50 + RNG.nextInt(80), () -> {
                    if (ONLINE.containsKey(b.profile.name()))
                        Chat.broadcastAsBot(server, b.profile.name(), b.rankIdx, echo[RNG.nextInt(echo.length)]);
                });
            }
        }
    }

    /** injecte une faute légère occasionnelle (réalisme humain). */
    private static String maybeTypo(String s) {
        if (RNG.nextInt(4) != 0) return s;            // 75 % : texte propre
        return switch (RNG.nextInt(4)) {
            case 0 -> s.replace("c'est", "cest").replace("qu'", "ku");
            case 1 -> s.replace("é", "e").replace("è", "e");
            case 2 -> s.isEmpty() ? s : s + s.charAt(s.length() - 1);   // dernière lettre doublée
            default -> s.replace(" ", RNG.nextBoolean() ? "  " : " ");
        };
    }

    private static boolean containsAny(String hay, String... needles) {
        for (String n : needles) if (hay.contains(n)) return true;
        return false;
    }

    private static void schedule(long tick, Runnable run) { TASKS.add(new Task(tick, run)); }

    // ── RÉSOLUTION DES SKINS (Mojang, async) ─────────────────────────────────
    private static void resolveProfilesAsync() {
        Thread t = new Thread(() -> {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            for (String name : POOL) {
                try {
                    Profile p = fetchProfile(http, name);
                    if (p != null) {
                        PROFILES.put(name, p);
                        // le pseudo réel Mojang peut différer de la casse du pool
                        BOT_UUIDS.add(p.uuid());
                        CoinZ.registerAlias(p.uuid(), p.name());
                    }
                } catch (Exception ignored) { /* repli géré à l'usage */ }
            }
        }, "harbor-bots-skins");
        t.setDaemon(true);
        t.start();
    }

    private static Profile fetchProfile(HttpClient http, String name) throws Exception {
        // 1) pseudo → UUID
        HttpResponse<String> r1 = http.send(
                HttpRequest.newBuilder(URI.create("https://api.mojang.com/users/profiles/minecraft/" + name))
                        .timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r1.statusCode() != 200) return null;
        JsonObject j1 = JsonParser.parseString(r1.body()).getAsJsonObject();
        String id = j1.get("id").getAsString();
        String realName = j1.has("name") ? j1.get("name").getAsString() : name;
        UUID uuid = dashUuid(id);

        // 2) UUID → propriété "textures" (skin)
        HttpResponse<String> r2 = http.send(
                HttpRequest.newBuilder(URI.create(
                                "https://sessionserver.mojang.com/session/minecraft/profile/" + id + "?unsigned=false"))
                        .timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        GameProfile game = new GameProfile(uuid, realName);
        boolean slim = false;
        if (r2.statusCode() == 200) {
            JsonObject j2 = JsonParser.parseString(r2.body()).getAsJsonObject();
            var props = j2.getAsJsonArray("properties");
            for (int i = 0; i < props.size(); i++) {
                JsonObject prop = props.get(i).getAsJsonObject();
                if (!"textures".equals(prop.get("name").getAsString())) continue;
                String value = prop.get("value").getAsString();
                String sig = prop.has("signature") ? prop.get("signature").getAsString() : null;
                game.getProperties().put("textures", new Property("textures", value, sig));
                slim = decodeSlim(value);
            }
        }
        return new Profile(realName, uuid, game, slim);
    }

    /** décode la base64 des textures pour savoir si le modèle est « slim » (Alex). */
    private static boolean decodeSlim(String base64) {
        try {
            String json = new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            JsonObject tex = o.getAsJsonObject("textures");
            if (tex == null || !tex.has("SKIN")) return false;
            JsonObject skin = tex.getAsJsonObject("SKIN");
            if (!skin.has("metadata")) return false;
            return "slim".equalsIgnoreCase(skin.getAsJsonObject("metadata").get("model").getAsString());
        } catch (Exception e) {
            return false;
        }
    }

    private static UUID dashUuid(String undashed) {
        String d = undashed.replaceFirst(
                "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})",
                "$1-$2-$3-$4-$5");
        return UUID.fromString(d);
    }

    /** profil de repli si Mojang est injoignable : UUID hors-ligne, skin par défaut. */
    private static Profile fallbackProfile(String name) {
        UUID uuid = UUID.nameUUIDFromBytes(("HarborBot:" + name).getBytes(StandardCharsets.UTF_8));
        return new Profile(name, uuid, new GameProfile(uuid, name), false);
    }

    // ── COMMANDE STAFF /bots ─────────────────────────────────────────────────
    private static void registerCommand() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("bots")
                        .requires(src -> {
                            ServerPlayerEntity pl = src.getPlayer();
                            return pl == null ? src.hasPermissionLevel(2)
                                    : Perms.has(pl, PermNodes.BOTS_ADMIN) || Perms.isOp(pl);
                        })
                        .executes(ctx -> { status(ctx.getSource()); return 1; })
                        .then(literal("on").executes(ctx -> {
                            enabled = true;
                            feedback(ctx.getSource(), "§aFaux joueurs ACTIVÉS.");
                            return 1;
                        }))
                        .then(literal("off").executes(ctx -> {
                            enabled = false;
                            despawnAll();
                            feedback(ctx.getSource(), "§cFaux joueurs DÉSACTIVÉS (tous retirés).");
                            return 1;
                        }))
                        .then(literal("spawn").executes(ctx -> {
                            if (!enabled) { feedback(ctx.getSource(), "§cActive d'abord : /bots on"); return 0; }
                            spawnOne();
                            feedback(ctx.getSource(), "§7Un bot arrive… (en ligne : " + ONLINE.size() + ")");
                            return 1;
                        }))
                        .then(literal("despawn").executes(ctx -> {
                            despawnOne();
                            feedback(ctx.getSource(), "§7Un bot repart… (en ligne : " + ONLINE.size() + ")");
                            return 1;
                        }))
                        .then(literal("count")
                                .then(argument("n", IntegerArgumentType.integer(MIN_TARGET, MAX_TARGET))
                                        .executes(ctx -> {
                                            targetCount = IntegerArgumentType.getInteger(ctx, "n");
                                            feedback(ctx.getSource(),
                                                    "§7Effectif cible : §e" + targetCount
                                                            + "§7 (ajustement progressif).");
                                            return 1;
                                        })))
                        .then(literal("where").executes(ctx -> { where(ctx.getSource()); return 1; }))
                        .then(literal("tp")
                                .then(argument("nom", StringArgumentType.word())
                                        .suggests((c, b) -> {
                                            for (String n : ONLINE.keySet()) b.suggest(n);
                                            return b.buildFuture();
                                        })
                                        .executes(ctx -> tpToBot(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "nom")))))));
    }

    /** /bots tp <nom> : téléporte le staff au corps du bot (par son entité). */
    private static int tpToBot(net.minecraft.server.command.ServerCommandSource src, String nom) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) { feedback(src, "§cRéservé aux joueurs."); return 0; }
        Active a = findOnline(nom);
        if (a == null || a.entity == null || !a.entity.isAlive()) {
            feedback(src, "§cBot introuvable / hors ligne : §f" + nom);
            return 0;
        }
        BotEntity e = a.entity;
        pl.teleport(server.getWorld(e.getWorld().getRegistryKey()),
                e.getX(), e.getY(), e.getZ(), e.getYaw(), 0);
        feedback(src, "§7Téléporté au bot §f" + a.profile.name() + "§7.");
        return 1;
    }

    /** /bots where : liste les bots en ligne, leur état et leur position. */
    private static void where(net.minecraft.server.command.ServerCommandSource src) {
        if (ONLINE.isEmpty()) { feedback(src, "§8  (aucun bot en ligne)"); return; }
        feedback(src, "§b⚓ Positions des faux joueurs :");
        for (Active a : ONLINE.values()) {
            BotEntity e = a.entity;
            String pos = (e != null && e.isAlive())
                    ? "§f" + (int) e.getX() + " " + (int) e.getY() + " " + (int) e.getZ()
                    : "§8?";
            feedback(src, "§7  " + a.profile.name() + " §8[" + stateLabel(a.state) + "]§7 " + pos);
        }
    }

    /** retrouve un bot en ligne par pseudo (insensible à la casse). */
    private static Active findOnline(String name) {
        Active exact = ONLINE.get(name);
        if (exact != null) return exact;
        for (Active a : ONLINE.values()) {
            if (a.profile.name().equalsIgnoreCase(name)) return a;
        }
        return null;
    }

    private static void status(net.minecraft.server.command.ServerCommandSource src) {
        feedback(src, "§b⚓ Faux joueurs Harbor");
        feedback(src, "§7  état : " + (enabled ? "§aactif" : "§cinactif"));
        feedback(src, "§7  en ligne : §f" + ONLINE.size() + "§7 / cible §f" + targetCount);
        feedback(src, "§7  profils/skins prêts : §f" + PROFILES.size() + "§7 / " + POOL.length);
        StringBuilder names = new StringBuilder();
        for (Active a : ONLINE.values()) {
            names.append(a.profile.name()).append(" §8‹")
                    .append(Ranks.RANKS[a.rankIdx].name()).append("›§7  ");
        }
        feedback(src, ONLINE.isEmpty() ? "§8  (aucun bot en ligne)" : "§7  " + names);
    }

    private static void feedback(net.minecraft.server.command.ServerCommandSource src, String msg) {
        src.sendFeedback(() -> Text.literal(msg), false);
    }
}
