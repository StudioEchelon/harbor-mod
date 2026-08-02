package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.util.SafeIO;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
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

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * VOTES — le cœur du système de vote côté jeu.
 *
 * <h2>Ce que fait cette classe</h2>
 * <ul>
 *   <li><b>Point d'entrée unique</b> {@link #processVote(String, String, String)} :
 *       appelé par {@link VotifierServer} (protocole Votifier v1/v2, hors thread
 *       serveur) et par la route HTTP {@code POST /vote} de {@link ShopApi}. Il
 *       re-planifie tout seul sur le thread serveur.</li>
 *   <li><b>Anti-doublon</b> par couple (joueur, site) sur la fenêtre de vote du
 *       site ({@code cooldownHours} de {@code config/harbor-votes.json}).</li>
 *   <li><b>Récompense</b> : clés de caisse + <b>Or</b> (barème du site), compteur
 *       personnel, {@link Voteparty#addVote(String)} pour le compteur global.
 *       <b>AUCUN CoinZ</b> : les CoinZ sont la monnaie PREMIUM (achetée en argent
 *       réel sur la boutique) — en distribuer contre un vote dévaloriserait ce
 *       qui est vendu. Le vote paie en Or ({@link Gold}, monnaie de jeu, état
 *       totalement séparé), en clés de caisse, en xp de passe et en jetons.</li>
 *   <li><b>Paliers cumulés</b> ({@link #MILESTONES}) : à partir d'un certain
 *       nombre TOTAL de votes, une récompense supplémentaire, <b>une seule fois
 *       par palier</b> (bitfield persisté dans {@code harbor_vote_state.json}).</li>
 *   <li><b>File d'attente hors ligne</b> : un vote reçu pour un joueur déconnecté
 *       est persisté et livré à sa prochaine connexion (pattern
 *       {@code NitroLucky.PENDING_GRANTS} : écriture disque IMMÉDIATE, c'est une
 *       récompense due).</li>
 *   <li><b>Série de votes</b> ({@link #streak(UUID)}) : jours consécutifs avec au
 *       moins un vote, paliers de bonus. Journée Harbor = {@link Quests#today()},
 *       exactement comme {@link Firestreak} — les deux séries coexistent sans se
 *       marcher dessus (l'une compte les connexions, l'autre les votes).</li>
 * </ul>
 *
 * <h2>Persistance</h2>
 * {@code harbor_votes.json} (compteur par joueur, format historique conservé),
 * {@code harbor_vote_state.json} (séries + horodatage du dernier vote par site),
 * {@code harbor_vote_pending.json} (votes dus aux joueurs hors ligne).
 */
public final class Votes {

    /** Or par défaut accordé à chaque vote (site sans barème propre).
     *  Calibré sur {@code Firestreak.goldAt} (150–900 Or pour une connexion
     *  quotidienne) : un vote vaut une petite journée, la vraie valeur du vote
     *  reste la CLÉ DE CAISSE. Ce n'est PAS de la monnaie premium. */
    public static final long VOTE_GOLD = 150L;

    private Votes() {}

    // ═══════════════════════════════════════════════════════════════════
    //  PALIERS DE VOTES CUMULÉS
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Un palier de votes CUMULÉS — objectif de long terme, réclamé une seule
     * fois. Rien de premium ici : clés de caisse, Or ({@link Gold}), xp de
     * passe ({@link BattlePass}), jetons de labo, et le trésor doré du dernier
     * palier (le légendaire de la table des caisses).
     *
     * @param votes  total de votes à atteindre
     * @param keys   clés de caisse
     * @param gold   Or (monnaie de JEU)
     * @param xp     xp de passe de combat
     * @param tokens jetons de laboratoire
     * @param treasures trésors dorés (légendaire de crate)
     */
    public record Milestone(int votes, int keys, long gold, int xp, int tokens, int treasures) {}

    /**
     * L'échelle. Calibrée sur le rythme réel : 4 sites (3 à 1 h 30, 1 à 24 h),
     * soit ~5 votes/jour pour un joueur régulier — 10 votes en 2 jours, 100 en
     * ~3 semaines, 1000 en ~6 mois. Le dernier palier doit valoir le coup.
     *
     * <p>⚠️ L'index dans cette liste EST le bit de persistance : on n'INSÈRE
     * jamais au milieu, on ajoute à la fin (sinon les paliers déjà réclamés
     * changent de sens). Plafond de 32 entrées (bitfield {@code int}).</p>
     */
    public static final List<Milestone> MILESTONES = List.of(
            new Milestone(10,   2,     500,    0, 0, 0),
            new Milestone(25,   3,   1_500,  250, 0, 0),
            new Milestone(50,   5,   3_000,  500, 1, 0),
            new Milestone(100,  8,   7_500, 1000, 1, 0),
            new Milestone(250, 12,  20_000, 2000, 2, 0),
            new Milestone(500, 20,  50_000, 4000, 3, 1),
            new Milestone(1000, 32, 120_000, 8000, 5, 3));

    /** libellé compact d'un palier (« 5 clés · 3 000 Or · 500 xp · 1 jeton »). */
    public static String milestoneLabel(Milestone m) {
        StringBuilder sb = new StringBuilder();
        if (m.keys() > 0) sb.append(m.keys()).append(m.keys() > 1 ? " clés" : " clé");
        if (m.gold() > 0) sep(sb).append(Gold.format(m.gold())).append(' ').append(Gold.SYMBOL);
        if (m.xp() > 0) sep(sb).append(m.xp()).append(" xp");
        if (m.tokens() > 0) sep(sb).append(m.tokens()).append(m.tokens() > 1 ? " jetons" : " jeton");
        if (m.treasures() > 0) sep(sb).append(m.treasures()).append(m.treasures() > 1 ? " trésors" : " trésor");
        return sb.length() == 0 ? "—" : sb.toString();
    }

    private static StringBuilder sep(StringBuilder sb) {
        if (sb.length() > 0) sb.append("  ·  ");
        return sb;
    }

    /** index du premier palier NON réclamé par ce joueur, ou -1 si tout est pris. */
    public static int nextMilestoneIndex(UUID id) {
        State st = STATE.get(id);
        int claimed = st == null ? 0 : st.milestones;
        for (int i = 0; i < MILESTONES.size(); i++) if ((claimed & (1 << i)) == 0) return i;
        return -1;
    }

    /** nombre de paliers déjà réclamés. */
    public static int milestonesDone(UUID id) {
        State st = STATE.get(id);
        return st == null ? 0 : Integer.bitCount(st.milestones);
    }

    // ── état en mémoire ─────────────────────────────────────────────────

    private static final class State {
        int streak;                 // jours consécutifs de vote
        int best;                   // meilleure série
        long lastDay = Long.MIN_VALUE;   // dernière journée Harbor avec un vote
        int milestones;             // bitfield des paliers cumulés DÉJÀ réclamés
        final Map<String, Long> lastBySite = new HashMap<>();  // siteId → epoch ms
    }

    private static final Map<UUID, Integer> VOTES = new HashMap<>();
    private static final Map<UUID, State> STATE = new HashMap<>();
    /** votes dus à des joueurs hors ligne : uuid → liste d'ids de site. */
    private static final Map<UUID, List<String>> PENDING = new HashMap<>();

    private static MinecraftServer server;

    // ═══════════════════════════════════════════════════════════════════
    //  INIT
    // ═══════════════════════════════════════════════════════════════════

    public static void init() {
        VoteCheck.init();      // second canal : le bouton « J'ai voté »
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            VoteSites.load();
            load();
            loadState();
            loadPending();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { save(); saveState(); });

        // livraison des votes reçus pendant que le joueur était hors ligne
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) ->
                srv.execute(() -> srv.execute(() -> flushPending(handler.player))));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            // /vote → écran client (sites, cooldowns, série, voteparty)
            dispatcher.register(literal("vote").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null) return 0;
                openScreen(pl);
                return 1;
            }));
            // /votetest <joueur> [site] (op) : simule un vote SANS passer par le
            // réseau — pour tester le circuit (barème, série, voteparty, file
            // hors-ligne) sans attendre un vrai site ni compter sur lui. Sans
            // [site], retombe sur VoteSites.FALLBACK comme avant. Fonctionne même
            // hors ligne (comme un vrai Votifier) : c'est un test du VRAI chemin
            // (processVote), pas une voie parallèle qui pourrait mentir.
            dispatcher.register(literal("votetest")
                    .requires(gg.echelon.harbor.game.perms.Perms.req(
                            gg.echelon.harbor.game.perms.PermNodes.VOTEADMIN))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> votetest(ctx.getSource(),
                                    StringArgumentType.getString(ctx, "joueur"), null))
                            .then(argument("site", StringArgumentType.word()).suggests(Suggest.VOTE_SITES)
                                    .executes(ctx -> votetest(ctx.getSource(),
                                            StringArgumentType.getString(ctx, "joueur"),
                                            StringArgumentType.getString(ctx, "site"))))));

            // /votereset <joueur> (op) : REMET À ZÉRO les fenêtres anti-doublon.
            //
            // Pourquoi cette commande existe : sans elle, on ne peut tester le
            // système qu'une fois toutes les 1 h 30 par site — et en support, un
            // joueur qui a bien voté mais dont le listing n'a jamais rien envoyé
            // reste bloqué jusqu'à l'expiration de SA fenêtre.
            //
            // ⚠️ Elle ne DONNE aucune récompense par elle-même : elle rouvre
            // seulement le droit d'en recevoir une. C'est déjà assez sensible
            // pour être derrière VOTEADMIN et JOURNALISÉE à chaque usage, avec
            // qui l'a lancée et sur qui.
            dispatcher.register(literal("votereset")
                    .requires(gg.echelon.harbor.game.perms.Perms.req(
                            gg.echelon.harbor.game.perms.PermNodes.VOTEADMIN))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> {
                                String target = StringArgumentType.getString(ctx, "joueur");
                                UUID uuid = resolveUuid(target);
                                if (uuid == null) {
                                    ctx.getSource().sendError(Text.literal("Joueur introuvable : " + target));
                                    return 0;
                                }
                                int cleared = resetWindows(uuid);
                                String by = ctx.getSource().getName();
                                Harbor.LOGGER.warn("Harbor — Vote : /votereset par {} sur {} ({}) "
                                        + "→ {} fenêtre(s) anti-doublon effacée(s).",
                                        by, target, uuid, cleared);
                                ctx.getSource().sendFeedback(() -> Text.literal(
                                        "Fenêtres de vote réinitialisées pour " + target
                                                + " (" + cleared + " site(s)). Le joueur peut de "
                                                + "nouveau encaisser un vote sur chaque site."), true);
                                ServerPlayerEntity online = ctx.getSource().getServer()
                                        .getPlayerManager().getPlayer(uuid);
                                if (online != null) refresh(online);
                                return 1;
                            })));
        });
    }

    /**
     * Efface les fenêtres anti-doublon d'un joueur (toutes plateformes) et sa
     * limite de fréquence de vérification. <b>Thread serveur.</b>
     *
     * <p>Ne touche NI au compteur de votes, NI à la série, NI aux paliers déjà
     * réclamés : réinitialiser une fenêtre doit rouvrir un droit, pas réécrire
     * l'histoire du joueur.</p>
     *
     * @return nombre de fenêtres effacées
     */
    public static synchronized int resetWindows(UUID id) {
        State st = STATE.get(id);
        int n = 0;
        if (st != null) {
            n = st.lastBySite.size();
            st.lastBySite.clear();
            saveState();
        }
        VoteCheck.clearRateLimit(id);
        return n;
    }

    /** envoie au client l'état complet de l'écran /vote (et l'ouvre). */
    public static void openScreen(ServerPlayerEntity pl) { pushState(pl, true); }

    /** pousse l'état sans forcer l'ouverture (rafraîchissement après un vote). */
    private static void pushState(ServerPlayerEntity pl, boolean open) {
        if (pl == null || pl.isDisconnected()) return;
        UUID id = pl.getUuid();
        // ── OÙ le bouton d'une ligne envoie le joueur ──
        // portalUrl configurée = le VOTE PASSE PAR LE SITE : une seule URL à
        // maintenir, c'est la page /vote du site qui présente les quatre chemins,
        // la jauge et le bouton « J'ai voté ». L'écran en jeu garde toute
        // l'information (état par site, temps restant, série, paliers) : seul le
        // GESTE d'aller voter part sur le site.
        // Vide = comportement historique, chaque ligne ouvre son listing.
        String portal = VoteSites.portalUrl();
        boolean viaPortal = portal != null && !portal.isBlank();
        boolean canCheck = false;
        List<gg.echelon.harbor.network.VoteDataPayload.Site> rows = new ArrayList<>();
        for (VoteSites.Site s : VoteSites.all()) {
            if (s.verifiable()) canCheck = true;
            rows.add(new gg.echelon.harbor.network.VoteDataPayload.Site(
                    s.name(), viaPortal ? portal : s.url(), s.rewardLabel(),
                    cooldownRemainingMs(id, s.id())));
        }
        // ── paliers cumulés : où en est ce joueur, quel est le prochain ──
        int idx = nextMilestoneIndex(id);
        int nextAt = idx < 0 ? 0 : MILESTONES.get(idx).votes();
        int prevAt = idx <= 0 ? 0 : MILESTONES.get(idx - 1).votes();
        String nextReward = idx < 0 ? "" : milestoneLabel(MILESTONES.get(idx));

        ServerPlayNetworking.send(pl, new gg.echelon.harbor.network.VoteDataPayload(
                count(id), streak(id), best(id), Voteparty.votes(), Voteparty.TARGET, open,
                milestonesDone(id), MILESTONES.size(), prevAt, nextAt, nextReward,
                canCheck, rows));
    }

    /** rafraîchit l'écran /vote d'un joueur SANS l'ouvrir (thread serveur). */
    public static void refresh(ServerPlayerEntity pl) { pushState(pl, false); }

    // ═══════════════════════════════════════════════════════════════════
    //  LECTURE
    // ═══════════════════════════════════════════════════════════════════

    public static int count(UUID id) { return VOTES.getOrDefault(id, 0); }

    /** série de votes en cours (0 si rompue). */
    public static int streak(UUID id) {
        State st = STATE.get(id);
        if (st == null) return 0;
        long today = Quests.today();
        return (st.lastDay == today || st.lastDay == today - 1) ? st.streak : 0;
    }

    public static int best(UUID id) {
        State st = STATE.get(id);
        return st == null ? 0 : st.best;
    }

    /** millisecondes restantes avant de pouvoir revoter sur {@code siteId} (0 = dispo). */
    public static long cooldownRemainingMs(UUID id, String siteId) {
        State st = STATE.get(id);
        if (st == null) return 0L;
        Long last = st.lastBySite.get(siteId);
        if (last == null) return 0L;
        VoteSites.Site s = VoteSites.byId(siteId);
        long cd = (s == null ? VoteSites.FALLBACK : s).cooldownMs();
        long left = last + cd - System.currentTimeMillis();
        return Math.max(0L, left);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  ENTRÉE : UN VOTE REÇU
    // ═══════════════════════════════════════════════════════════════════

    /**
     * UN VOTE VALIDÉ par un site de listing. <b>Sûr hors thread serveur</b> :
     * si on n'y est pas, la méthode se re-planifie et rend la main tout de suite
     * (le listener Votifier ne doit jamais bloquer sur le tick serveur).
     *
     * @param serviceName nom de service annoncé par le site (correspondance tolérante)
     * @param username    pseudo du votant tel que saisi sur le site
     * @param address     IP du votant (journalisée seulement, jamais utilisée pour décider)
     * @return true si le vote a été pris en compte (ou mis en file), false s'il a
     *         été rejeté (pseudo vide / doublon dans la fenêtre du site)
     */
    public static boolean processVote(String serviceName, String username, String address) {
        MinecraftServer srv = server;
        if (srv == null) {
            Harbor.LOGGER.warn("Harbor — Vote de « {} » ({}) reçu avant le démarrage du serveur, ignoré.",
                    username, serviceName);
            return false;
        }
        if (!srv.isOnThread()) {
            srv.execute(() -> processVote(serviceName, username, address));
            return true;   // accepté pour traitement — la réponse réseau ne dépend pas du résultat
        }
        return applyVote(srv, serviceName, username, address);
    }

    private static synchronized boolean applyVote(MinecraftServer srv, String serviceName,
                                                  String username, String address) {
        if (username == null || username.isBlank()) {
            Harbor.LOGGER.warn("Harbor — Vote sans pseudo (service={}), ignoré.", serviceName);
            return false;
        }
        String name = username.trim();

        VoteSites.Site site = VoteSites.match(serviceName);
        if (site == null) {
            site = VoteSites.FALLBACK;
            Harbor.LOGGER.warn("Harbor — Vote : service « {} » inconnu du catalogue "
                    + "(config/harbor-votes.json) → récompense par défaut appliquée.", serviceName);
        }

        UUID uuid = resolveUuid(name);
        if (uuid == null) {
            Harbor.LOGGER.warn("Harbor — Vote : pseudo « {} » non résolu (service={}), vote perdu.",
                    name, site.id());
            return false;
        }
        ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(uuid);
        if (pl == null && (srv.getUserCache() == null
                || srv.getUserCache().getByUuid(uuid).isEmpty())) {
            // hors-ligne : un nom inconnu FABRIQUE un profil, on le dit clairement
            Harbor.LOGGER.warn("Harbor — Vote : pseudo « {} » jamais vu sur ce serveur "
                    + "(profil dérivé {}). Faute de frappe sur le site ?", name, uuid);
        }

        // ── anti-doublon (joueur, site) sur la fenêtre du site ──
        State st = STATE.computeIfAbsent(uuid, k -> new State());
        long now = System.currentTimeMillis();
        Long last = st.lastBySite.get(site.id());
        if (last != null && now - last < site.cooldownMs()) {
            Harbor.LOGGER.info("Harbor — Vote : doublon ignoré pour {} sur {} "
                    + "({} min restantes sur la fenêtre).", name, site.id(),
                    (site.cooldownMs() - (now - last)) / 60_000L);
            return false;
        }
        st.lastBySite.put(site.id(), now);

        Harbor.LOGGER.info("Harbor — Vote validé : {} sur {} (ip={})",
                name, site.id(), address == null || address.isBlank() ? "?" : address);

        // ── série de votes (une seule fois par journée Harbor) ──
        int streakBefore = st.streak;
        long today = Quests.today();
        if (st.lastDay != today) {
            st.streak = (st.lastDay == today - 1) ? st.streak + 1 : 1;
            st.lastDay = today;
            st.best = Math.max(st.best, st.streak);
        }
        boolean streakGrew = st.streak != streakBefore;
        saveState();

        // ── compteur global (annonce + jauge voteparty) ──
        Voteparty.addVote(name);

        if (pl != null) {
            reward(pl, site, streakGrew ? st.streak : 0);
        } else {
            PENDING.computeIfAbsent(uuid, k -> new ArrayList<>()).add(site.id());
            savePending();     // récompense DUE : écriture disque immédiate
            Harbor.LOGGER.info("Harbor — Vote : {} hors ligne, récompense « {} » mise en file.",
                    name, site.id());
        }
        return true;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  RÉCOMPENSE
    // ═══════════════════════════════════════════════════════════════════

    /** un vote validé, joueur en ligne (thread serveur uniquement).
     *  @param streakDay jour de série atteint, ou 0 si la série n'a pas bougé */
    private static void reward(ServerPlayerEntity pl, VoteSites.Site site, int streakDay) {
        MinecraftServer srv = pl.getServer();
        if (srv == null) return;
        UUID id = pl.getUuid();
        VOTES.merge(id, 1, Integer::sum);
        save();

        int keys = Math.max(0, site.keys());
        long gold = Math.max(0L, site.gold());
        // bonus de série : cumulé au barème du site
        int bonusKeys = streakKeys(streakDay);
        long bonusGold = streakGold(streakDay);
        keys += bonusKeys;
        gold += bonusGold;

        if (keys > 0) Crates.giveKey(pl, keys);
        if (gold > 0) Gold.add(id, gold);

        // grade temporaire optionnel (ex. récompense TikTok) — extension additive :
        // shopGrant() PROLONGE depuis max(maintenant, expiration existante), jamais
        // de raccourcissement. Le groupe doit déjà exister (créé côté Perms).
        if (site.grantsGroup()) {
            String err = gg.echelon.harbor.game.perms.Perms.shopGrant(
                    pl.getGameProfile().getName(), site.grantGroup(), site.grantMs());
            if (err != null) {
                Harbor.LOGGER.warn("Harbor — Vote : octroi du grade « {} » à {} a échoué : {}",
                        site.grantGroup(), pl.getGameProfile().getName(), err);
            }
        }

        StringBuilder label = new StringBuilder(site.rewardLabel());
        if (bonusKeys > 0 || bonusGold > 0) {
            label.append("  ·  série ").append(streakDay).append(" j");
        }

        // grand bandeau de remerciement (intensité « vote », déjà câblée client)
        ShopApi.sendThanks(pl, "vote", label.toString());

        Notify.info(pl, Text.literal("🗳 ").setStyle(Chat.style(0x5AE68C))
                .append(Text.literal("Merci pour ton vote sur ").setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(site.name()).setStyle(Chat.style(0x8FD8FF)))
                .append(Text.literal(" — " + label).setStyle(Chat.style(0xFFD060))), Notify.GREEN);

        if (streakDay > 0) {
            Notify.info(pl, Text.literal("🔥 ").setStyle(Chat.style(0xF2B33D))
                    .append(Text.literal("Série de votes : jour " + streakDay)
                            .setStyle(Chat.style(0xE8F5EC))), Notify.GOLD);
        }

        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.7f, 1.2f);

        // paliers de votes CUMULÉS : franchis ici, donc aussi bien pour un vote
        // reçu en ligne que pour un vote livré par la file d'attente hors ligne
        // (flushPending rappelle cette même méthode, joueur connecté).
        grantMilestones(pl);

        // rafraîchit l'écran /vote SEULEMENT s'il est déjà ouvert (open=false) :
        // un vote validé en pleine partie ne doit jamais voler le focus au joueur.
        pushState(pl, false);
    }

    /** clés bonus du palier de série {@code d} (0 = pas de palier). */
    public static int streakKeys(int d) {
        return switch (d) {
            case 3 -> 1; case 7 -> 2; case 14 -> 3; case 30 -> 5; case 60 -> 8; case 100 -> 12;
            default -> (d > 7 && d % 7 == 0) ? 1 : 0;
        };
    }

    /** Or bonus du palier de série {@code d}. Remplace l'ancien bonus CoinZ :
     *  même intention (récompenser la régularité), monnaie de JEU. */
    public static long streakGold(int d) {
        return switch (d) {
            case 7 -> 750; case 14 -> 1_500; case 30 -> 3_000;
            case 60 -> 6_000; case 100 -> 12_000; default -> 0L;
        };
    }

    // ═══════════════════════════════════════════════════════════════════
    //  PALIERS CUMULÉS — attribution
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Verse tous les paliers franchis et non encore réclamés (thread serveur,
     * joueur EN LIGNE). Idempotent : le bit est posé avant le versement et
     * l'état est écrit tout de suite — une récompense due ne doit pas dépendre
     * d'un arrêt propre du serveur.
     */
    private static void grantMilestones(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        int total = count(id);
        State st = STATE.computeIfAbsent(id, k -> new State());
        for (int i = 0; i < MILESTONES.size(); i++) {
            Milestone m = MILESTONES.get(i);
            if (total < m.votes()) break;               // liste triée : rien au-delà
            int bit = 1 << i;
            if ((st.milestones & bit) != 0) continue;   // déjà réclamé
            st.milestones |= bit;
            applyMilestone(pl, m);
            // persistance APRÈS CHAQUE palier individuel (pas après la boucle
            // entière) : un vétéran migré peut franchir plusieurs paliers d'un
            // coup, et un crash entre deux versements ne doit pas faire perdre le
            // bit d'un palier déjà payé (→ doublon au prochain vote).
            saveState();
        }
    }

    /** versement effectif d'un palier + annonce (fil d'infos + toast, jamais le chat). */
    private static void applyMilestone(ServerPlayerEntity pl, Milestone m) {
        UUID id = pl.getUuid();
        if (m.keys() > 0) Crates.giveKey(pl, m.keys());
        if (m.gold() > 0) Gold.add(id, m.gold());
        if (m.xp() > 0) BattlePass.addXp(pl, m.xp(), "palier de votes " + m.votes());
        if (m.tokens() > 0)
            pl.getInventory().offerOrDrop(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborNewItems.LAB_TOKEN, m.tokens()));
        if (m.treasures() > 0)
            pl.getInventory().offerOrDrop(new net.minecraft.item.ItemStack(
                    gg.echelon.harbor.HarborBlocks.GOLDEN_TREASURE, m.treasures()));

        String label = milestoneLabel(m);
        Harbor.LOGGER.info("Harbor — Vote : palier {} votes atteint par {} → {}",
                m.votes(), pl.getGameProfile().getName(), label);

        Notices.toast(pl, "🏅", "toast.harbor.vote.milestone", String.valueOf(m.votes()), Notices.GOLD);
        Notify.info(pl, Text.literal("🏅 ").setStyle(Chat.style(0xFFD060))
                .append(Text.literal("Palier de votes : " + m.votes() + " votes  —  ")
                        .setStyle(Chat.style(0xE8F5EC)))
                .append(Text.literal(label).setStyle(Chat.style(0xFFD060))), Notify.GOLD);

        pl.getServerWorld().playSound(null, pl.getBlockPos(),
                SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1.0f);
    }

    /** implémentation de /votetest (avec ou sans [site]). La fenêtre anti-doublon
     *  du site simulé est purgée avant, sinon deux tests d'affilée sur le même
     *  site seraient silencieusement ignorés (le problème que /votereset existe
     *  déjà pour résoudre en cas normal). Fonctionne hors ligne : {@link
     *  #processVote} met alors la récompense en file, exactement comme un vrai
     *  Votifier reçu pendant l'absence du joueur. */
    private static synchronized int votetest(ServerCommandSource src, String pseudo, String siteId) {
        VoteSites.Site site = siteId == null ? VoteSites.FALLBACK : VoteSites.byId(siteId);
        if (site == null) {
            src.sendError(Text.literal("Site inconnu : " + siteId
                    + " — voir /votetest <joueur> pour la liste par tabulation."));
            return 0;
        }
        UUID uuid = resolveUuid(pseudo);
        if (uuid == null) {
            src.sendError(Text.literal("Joueur introuvable : " + pseudo));
            return 0;
        }
        State st = STATE.get(uuid);
        if (st != null) st.lastBySite.remove(site.id());

        if (!processVote(site.id(), pseudo, "votetest")) {
            src.sendError(Text.literal("Simulation refusée pour " + pseudo + " (voir les logs serveur)."));
            return 0;
        }
        boolean online = src.getServer().getPlayerManager().getPlayer(uuid) != null;
        src.sendFeedback(() -> Text.literal("§b⚑ Vote simulé : " + pseudo + " sur « " + site.name() + " » — "
                + "récompense " + (online ? "versée." : "mise en file (joueur hors ligne).")
                + " §7Aucun site externe n'a été notifié — ceci ne compte pas pour de vrai."), true);
        return 1;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  FILE D'ATTENTE HORS LIGNE
    // ═══════════════════════════════════════════════════════════════════

    /** livre les votes reçus pendant l'absence du joueur (thread serveur). */
    private static synchronized void flushPending(ServerPlayerEntity pl) {
        if (pl == null || pl.isDisconnected()) return;
        List<String> due = PENDING.get(pl.getUuid());
        if (due == null || due.isEmpty()) return;
        int total = due.size();
        // versement PUIS persistance, retrait un par un : un crash entre les deux
        // ne peut faire perdre au pire que la récompense EN COURS (rejouée au
        // prochain login), jamais une récompense déjà versée — l'ordre inverse
        // (persister l'absence de dette avant de verser) pouvait faire perdre
        // silencieusement une récompense jamais payée.
        while (!due.isEmpty()) {
            String siteId = due.remove(0);
            VoteSites.Site s = VoteSites.byId(siteId);
            reward(pl, s == null ? VoteSites.FALLBACK : s, 0);
            if (due.isEmpty()) PENDING.remove(pl.getUuid());
            savePending();
        }
        Harbor.LOGGER.info("Harbor — Vote : {} récompense(s) en attente livrée(s) à {}.",
                total, pl.getGameProfile().getName());
    }

    // ── résolution pseudo/UUID (thread serveur) ─────────────────────────
    /** ⚠️ ORDRE CRITIQUE : UUID d'abord, pseudo ensuite (cf. {@code ShopApi.resolveUuid}). */
    private static UUID resolveUuid(String playerOrUuid) {
        try { return UUID.fromString(playerOrUuid); } catch (IllegalArgumentException ignored) { /* pseudo */ }
        return CoinZ.resolve(playerOrUuid);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  PERSISTANCE
    // ═══════════════════════════════════════════════════════════════════

    private static Path file(String name) {
        return server.getSavePath(WorldSavePath.ROOT).resolve(name);
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : VOTES.entrySet()) root.addProperty(e.getKey().toString(), e.getValue());
        try {
            SafeIO.writeString(file("harbor_votes.json"), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde votes impossible", e);
        }
    }

    private static void load() {
        VOTES.clear();
        try {
            Path f = file("harbor_votes.json");
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                try {
                    VOTES.put(UUID.fromString(e.getKey()), e.getValue().getAsInt());
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — Votes : entrée illisible ignorée ({}) : {}", e.getKey(), bad.toString());
                }
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement votes impossible", e);
        }
    }

    private static void saveState() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : STATE.entrySet()) {
            State st = e.getValue();
            JsonObject o = new JsonObject();
            o.addProperty("streak", st.streak);
            o.addProperty("best", st.best);
            o.addProperty("lastDay", st.lastDay);
            o.addProperty("milestones", st.milestones);
            JsonObject sites = new JsonObject();
            for (var s : st.lastBySite.entrySet()) sites.addProperty(s.getKey(), s.getValue());
            o.add("sites", sites);
            root.add(e.getKey().toString(), o);
        }
        try {
            SafeIO.writeString(file("harbor_vote_state.json"), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde état des votes impossible", e);
        }
    }

    private static void loadState() {
        STATE.clear();
        try {
            Path f = file("harbor_vote_state.json");
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                try {
                    JsonObject o = e.getValue().getAsJsonObject();
                    State st = new State();
                    if (o.has("streak")) st.streak = o.get("streak").getAsInt();
                    if (o.has("best")) st.best = o.get("best").getAsInt();
                    if (o.has("lastDay")) st.lastDay = o.get("lastDay").getAsLong();
                    // absent = état d'avant les paliers : le bitfield reste à 0, donc
                    // un vétéran déjà à 80 votes débloquera RÉTROACTIVEMENT les paliers
                    // 10/25/50 à son prochain vote. C'est voulu : il les a mérités.
                    if (o.has("milestones")) st.milestones = o.get("milestones").getAsInt();
                    if (o.has("sites")) {
                        for (var s : o.getAsJsonObject("sites").entrySet())
                            st.lastBySite.put(s.getKey(), s.getValue().getAsLong());
                    }
                    STATE.put(UUID.fromString(e.getKey()), st);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — Votes : état illisible ignoré ({}) : {}", e.getKey(), bad.toString());
                }
            }
            Harbor.LOGGER.info("Harbor — Votes : {} série(s) de vote chargée(s).", STATE.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement état des votes impossible", e);
        }
    }

    private static void savePending() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        for (var e : PENDING.entrySet()) {
            JsonArray arr = new JsonArray();
            for (String s : e.getValue()) arr.add(s);
            root.add(e.getKey().toString(), arr);
        }
        try {
            SafeIO.writeString(file("harbor_vote_pending.json"), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde des votes en attente impossible", e);
        }
    }

    private static void loadPending() {
        PENDING.clear();
        try {
            Path f = file("harbor_vote_pending.json");
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (var e : root.entrySet()) {
                try {
                    List<String> list = new ArrayList<>();
                    for (var s : e.getValue().getAsJsonArray()) list.add(s.getAsString());
                    if (!list.isEmpty()) PENDING.put(UUID.fromString(e.getKey()), list);
                } catch (Exception bad) {
                    Harbor.LOGGER.warn("Harbor — Votes : file d'attente illisible ignorée ({}) : {}",
                            e.getKey(), bad.toString());
                }
            }
            if (!PENDING.isEmpty())
                Harbor.LOGGER.info("Harbor — Votes : {} joueur(s) avec des récompenses en attente.",
                        PENDING.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement des votes en attente impossible", e);
        }
    }
}
