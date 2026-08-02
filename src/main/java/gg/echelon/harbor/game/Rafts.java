package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.WorldBorderInitializeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.stat.Stats;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Difficulty;
import net.minecraft.world.World;
import net.minecraft.world.border.WorldBorder;
import xyz.nucleoid.fantasy.Fantasy;
import xyz.nucleoid.fantasy.RuntimeWorldConfig;
import xyz.nucleoid.fantasy.RuntimeWorldHandle;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * ISOLATION TOTALE : chaque joueur possède SON PROPRE monde-radeau, un océan
 * plat privé, généré à la demande via Fantasy et identifié par son UUID
 * ({@code harbor:raft/<uuid>}). Plus de spirale ni de parcelles partagées :
 * aucune rencontre fortuite, aucun PvP ouvert. On ne rejoint le radeau d'un
 * autre QUE sur invitation ({@code /raft inviter} + {@code /raft visiter}).
 *
 * <p>Le générateur de chaque monde-radeau est CELUI de {@code harbor:ocean}
 * (dimension « gabarit », désormais sans joueur) : océan plat identique. La
 * dimension gabarit sert aussi de type de dimension partagé.</p>
 *
 * <p>Perf : les mondes vides sont déchargés à la déconnexion
 * ({@link #unloadEmpty}) et ne tiquent pas quand personne n'y est
 * ({@code setTickWhenEmpty(false)}). Le nombre de mondes chargés est donc
 * naturellement borné par le nombre de joueurs en ligne (+ leurs invités).</p>
 */
public final class Rafts {

    /**
     * PLAFOND UNIQUE de la taille d'un radeau — borne le flood-fill partagé
     * ({@link BlockSail}) et l'aperçu 3D de {@code /raft} ({@link RaftPreview}).
     * Le radeau est une STRUCTURE STATIQUE en blocs réels : il n'y a plus
     * d'entité porteuse, donc plus de collision custom ni de blocs virtuels.
     */
    public static final int MAX_RAFT_BLOCKS = 10_000;

    /**
     * Dimension GABARIT {@code harbor:ocean} : plus aucun joueur n'y va (chaque
     * joueur a son propre monde). On la garde enregistrée uniquement pour en
     * réutiliser le générateur plat + le type de dimension. Les systèmes de
     * génération (îles, épaves, structures, relief) restent branchés dessus :
     * comme personne n'y charge de chunk, ils ne se déclenchent jamais dans les
     * mondes-radeau privés — exactement ce qu'on veut (un océan plat privé n'a
     * pas besoin d'îles).
     */
    public static final RegistryKey<World> OCEAN =
            RegistryKey.of(RegistryKeys.WORLD, Identifier.of("harbor", "ocean"));

    /** type de dimension partagé par tous les mondes-radeau (= celui de l'océan). */
    private static final RegistryKey<net.minecraft.world.dimension.DimensionType> OCEAN_DIM_TYPE =
            RegistryKey.of(RegistryKeys.DIMENSION_TYPE, Identifier.of("harbor", "ocean"));

    /** carte de spawn « Haute Mer » (map sauvegardée, cf. {@link Spawn}). */
    public static final RegistryKey<World> HAUTEMER =
            RegistryKey.of(RegistryKeys.WORLD, Identifier.of("harbor", "hautemer"));

    /** poignées Fantasy des mondes-radeau actuellement chargés (pour l'unload). */
    // surface réelle de l'océan plat harbor:ocean (min_y 320 + bedrock 1 + deepslate 8
    // + stone 10 + gravel 3 + sand 2 + water 40 = 384) : FlatChunkGenerator.getSeaLevel()
    // renvoie -63 en dur côté vanilla (ignore le preset plat), donc inutilisable ici.
    // La colonne d'eau utile ne fait plus que 40 blocs (fond plat à 343) — la
    // SURFACE, elle, n'a pas bougé : tout le mod suppose 384.
    public static final int OCEAN_SURFACE_Y = 384;

    /** surface d'eau de la map « Haute Mer » (map vanilla sauvegardée, mer à ~63). */
    public static final int HAUTEMER_SURFACE_Y = 63;

    /**
     * Surface d'eau du monde-mer donné : océan gabarit et mondes-radeau = 384,
     * Haute Mer = 63 (map vanilla). Sert aux calculs de PROFONDEUR (pression,
     * journal) — un niveau unique de 384 noyait la Haute Mer sous 320 m fictifs.
     */
    public static int seaSurfaceY(ServerWorld w) {
        return w.getRegistryKey().equals(HAUTEMER) ? HAUTEMER_SURFACE_Y : OCEAN_SURFACE_Y;
    }

    private static final Map<UUID, RuntimeWorldHandle> HANDLES = new HashMap<>();

    /**
     * Nombre de passages consécutifs « monde vide » par propriétaire. Le
     * balayage périodique exige 2 passages avant de décharger : un TP entrant
     * (createAndSend / visit) ne doit jamais se faire couper le monde sous les
     * pieds — Fantasy renverrait le joueur au spawn de l'overworld.
     */
    private static final Map<UUID, Integer> EMPTY_STREAK = new HashMap<>();

    /** position du pont du radeau, DANS le monde privé du joueur (≈ 0, y, 0). */
    private static final Map<UUID, BlockPos> RAFTS = new HashMap<>();
    private static final Map<UUID, String> NAMES = new HashMap<>();
    /** équipage : amis invités sur le raft (owner → membres). SEUL moyen de se voir. */
    private static final Map<UUID, java.util.Set<UUID>> MEMBERS = new HashMap<>();
    private static MinecraftServer server;

    private Rafts() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        initProtection();

        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            NAMES.put(pl.getUuid(), pl.getGameProfile().getName());
            // Le joueur peut se reconnecter DIRECTEMENT dans son monde-radeau
            // (point de réapparition). Vanilla vient de lui envoyer la bordure de
            // l'OVERWORLD (PlayerManager.sendWorldInfo utilise TOUJOURS
            // getOverworld().getWorldBorder()) : on (re)pose la bonne et on
            // l'envoie explicitement, sinon il ne voit AUCUNE bordure.
            ServerWorld w = pl.getServerWorld();
            Identifier dim = w.getRegistryKey().getValue();
            if (dim.getNamespace().equals("harbor") && dim.getPath().startsWith("raft/")) {
                try {
                    UUID owner = UUID.fromString(dim.getPath().substring("raft/".length()));
                    // RE-VÉRIFICATION D'APPARTENANCE : sans elle, un joueur
                    // déconnecté sur le radeau d'un autre puis retiré de
                    // l'équipage se reconnectait toujours dedans — le kick ne
                    // renvoyait que les joueurs EN LIGNE.
                    if (!owner.equals(pl.getUuid())
                            && !MEMBERS.getOrDefault(owner, java.util.Set.of()).contains(pl.getUuid())) {
                        createAndSend(pl);
                        return;
                    }
                    applyBorder(w, owner, owner.equals(pl.getUuid()) ? pl : null);
                } catch (IllegalArgumentException ignored) { /* uuid malformé */ }
                sendBorder(w, pl);
                return;
            }
            // PILIER 1 — SPAWN SUR LE RADEAU, TOUJOURS.
            // On arrive ici quand le joueur n'est PAS dans son monde-radeau :
            // première connexion, ou point de réapparition resté dans
            // l'overworld (il atterrissait alors au milieu d'un biome, et le
            // pilier 1 ne pouvait pas se produire).
            // `createAndSend` couvre les deux cas : il crée le radeau s'il
            // n'existe pas, sinon il renvoie sur l'existant. Le TP est donc
            // désormais FORCÉ à chaque connexion hors radeau.
            // Différé d'un tick : le JOIN vanilla vient de poser le joueur dans sa
            // dimension de réapparition, un TP synchrone ici serait écrasé.
            srv.execute(() -> {
                if (pl.isRemoved() || pl.networkHandler == null) return;
                createAndSend(pl);
            });
        });

        // déchargement des mondes vides : événementiel (à la déconnexion), pas de scan par tick.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> unloadEmpty(srv));

        // recalcul périodique (5 s) de la bordure de chaque raft déjà créé, pour
        // les joueurs en ligne : la bordure grandit en live avec le temps de jeu,
        // sans avoir besoin de se reconnecter. Throttlé comme Achievements.scan().
        Perf.tick("radeaux", srv -> {
            // BALAYAGE PÉRIODIQUE (60 s) — correctif de fuite de ServerWorld.
            // unloadEmpty() n'était branché QUE sur DISCONNECT. En solo cet
            // événement ne survient jamais pendant la partie, alors que
            // raftWorld() est aussi ouvert par worldById(), raftWorldOf()
            // (aperçu 3D de /raft) et visit(). Chaque monde ouvert reste dans
            // server.getWorlds() et est parcouru par tickWorlds à chaque tick.
            if (srv.getTicks() % 1200 == 0 && !HANDLES.isEmpty()) {
                unloadEmpty(srv, 2);
                int live = liveRaftWorlds(srv);
                if (live > HANDLES.size()) {
                    Harbor.LOGGER.warn("Harbor — {} monde(s)-radeau vivant(s) pour {} poignée(s) Fantasy : "
                            + "{} orphelin(s) que unloadEmpty() ne peut plus fermer.",
                            live, HANDLES.size(), live - HANDLES.size());
                }
            }
            if (srv.getTicks() % 100 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                if (home(pl.getUuid()) == null) continue;
                ServerWorld w = srv.getWorld(RegistryKey.of(RegistryKeys.WORLD, raftDimId(pl.getUuid())));
                if (w != null) applyBorder(w, pl.getUuid(), pl);
            }
        });

        // DIAGNOSTIC : /harbor mondes — recensement des mondes vivants et de leur
        // population d'entités. Brigadier fusionne ce littéral « harbor » avec
        // celui de Perf. Sans ce compteur, toute conclusion sur une accumulation
        // d'entités ou de mondes reste une supposition.
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("harbor").then(literal("mondes").executes(ctx -> {
                    MinecraftServer srv = ctx.getSource().getServer();
                    ctx.getSource().sendFeedback(() -> Text.literal("§b⚓ Harbor mondes §7— poignées radeau : §f"
                            + HANDLES.size() + " §7/ mondes radeau vivants : §f" + liveRaftWorlds(srv)), false);
                    for (ServerWorld w : srv.getWorlds()) {
                        // recensement par type : une seule passe sur l'index d'entités du monde.
                        java.util.Map<String, Integer> byType = new java.util.TreeMap<>();
                        int[] total = {0};
                        w.iterateEntities().forEach(e -> {
                            total[0]++;
                            byType.merge(net.minecraft.registry.Registries.ENTITY_TYPE
                                    .getId(e.getType()).toString(), 1, Integer::sum);
                        });
                        int chunks = w.getChunkManager().getLoadedChunkCount();
                        final String head = String.format(
                                "§f%-34s §7chunks §e%4d §7entités §%s%4d §7joueurs §f%d",
                                w.getRegistryKey().getValue(), chunks,
                                total[0] >= 400 ? "c" : total[0] >= 150 ? "e" : "a",
                                total[0], w.getPlayers().size());
                        ctx.getSource().sendFeedback(() -> Text.literal(head), false);
                        // on ne détaille que ce qui pèse (>= 10) pour ne pas noyer le chat.
                        for (var en : byType.entrySet()) {
                            if (en.getValue() < 10) continue;
                            final String line = String.format("   §8%-40s §f%d", en.getKey(), en.getValue());
                            ctx.getSource().sendFeedback(() -> Text.literal(line), false);
                        }
                    }
                    return 1;
                }))));

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("raft")
                        .executes(ctx -> {                     // /raft → ouvre l'interface
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) sendUi(pl);
                            return 1;
                        })
                        .then(literal("go").executes(ctx -> {  // TP direct (bouton de l'UI)
                            ServerPlayerEntity pl = ctx.getSource().getPlayer();
                            if (pl != null) createAndSend(pl);
                            return 1;
                        }))
                        .then(literal("inviter")
                                .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                        .executes(ctx -> invite(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "joueur")))))
                        .then(literal("kick")
                                .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                        .executes(ctx -> kick(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "joueur")))))
                        .then(literal("visiter")
                                .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                                        .executes(ctx -> visit(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "joueur")))))));
    }

    // ── mondes-radeau par joueur (Fantasy) ─────────────────────────────

    /** id de la dimension privée d'un joueur : {@code harbor:raft/<uuid>}. */
    public static Identifier raftDimId(UUID owner) {
        return Identifier.of("harbor", "raft/" + owner.toString());
    }

    /**
     * Ouvre (ou crée) le monde-radeau privé d'un joueur et le renvoie. Le monde
     * est persistant : ses fichiers vivent dans
     * {@code world/dimensions/harbor/raft/<uuid>/}. Idempotent.
     */
    public static ServerWorld raftWorld(MinecraftServer srv, UUID owner) {
        RegistryKey<World> key = RegistryKey.of(RegistryKeys.WORLD, raftDimId(owner));
        ServerWorld live = srv.getWorld(key);
        if (live != null) return live;

        ServerWorld template = srv.getWorld(OCEAN);
        if (template == null) {
            Harbor.LOGGER.error("Harbor — dimension gabarit harbor:ocean introuvable !");
            return srv.getOverworld();
        }
        RuntimeWorldConfig cfg = new RuntimeWorldConfig()
                .setDimensionType(OCEAN_DIM_TYPE)
                .setGenerator(template.getChunkManager().getChunkGenerator())
                .setSeed(0L)
                .setDifficulty(Difficulty.NORMAL)
                .setShouldTickTime(true);
        RuntimeWorldHandle handle = Fantasy.get(srv).getOrOpenPersistentWorld(raftDimId(owner), cfg);
        handle.setTickWhenEmpty(false);
        HANDLES.put(owner, handle);
        return handle.asWorld();
    }

    /**
     * Résout un monde par son identifiant de dimension, en OUVRANT le monde-radeau
     * privé si l'id est de la forme {@code harbor:raft/<uuid>} (les mondes-radeau
     * ne sont pas chargés en permanence). Utilisé par les home/tp cross-dimension.
     * Renvoie null si le monde est introuvable.
     */
    public static ServerWorld worldById(MinecraftServer srv, Identifier id) {
        if (id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/")) {
            try {
                UUID owner = UUID.fromString(id.getPath().substring("raft/".length()));
                return raftWorld(srv, owner);
            } catch (IllegalArgumentException ignored) { /* uuid malformé → fallback */ }
        }
        return srv.getWorld(RegistryKey.of(RegistryKeys.WORLD, id));
    }

    /** vrai si {@code w} est un monde « mer Harbor » (radeau privé, haute mer ou gabarit). */
    public static boolean isSeaWorld(ServerWorld w) {
        Identifier id = w.getRegistryKey().getValue();
        return id.getNamespace().equals("harbor")
                && (id.getPath().startsWith("raft/") || id.getPath().equals("hautemer")
                    || id.getPath().equals("ocean"));
    }

    /** décharge tous les mondes-radeau désormais vides (appelé à la déconnexion). */
    public static void unloadEmpty(MinecraftServer srv) {
        unloadEmpty(srv, 1);
    }

    /**
     * Décharge les mondes-radeau vides.
     *
     * <p>{@code minStreak} = nombre de passages consécutifs « vide » exigés avant
     * de décharger. 1 à la déconnexion (le joueur est parti, aucune course
     * possible) ; 2 pour le balayage périodique, parce qu'un TP entrant
     * ({@code createAndSend} / {@code visit}) ne doit jamais se faire retirer le
     * monde sous les pieds — Fantasy renverrait alors le joueur au spawn de
     * l'overworld.</p>
     */
    public static void unloadEmpty(MinecraftServer srv, int minStreak) {
        var it = HANDLES.entrySet().iterator();
        int closed = 0;
        while (it.hasNext()) {
            var e = it.next();
            ServerWorld w = e.getValue().asWorld();
            if (w != null && !w.getPlayers().isEmpty()) { EMPTY_STREAK.remove(e.getKey()); continue; }
            if (EMPTY_STREAK.merge(e.getKey(), 1, Integer::sum) < minStreak) continue;
            try { e.getValue().unload(); closed++; } catch (Exception ex) {
                Harbor.LOGGER.warn("Déchargement monde-radeau échoué", ex);
            }
            EMPTY_STREAK.remove(e.getKey());
            it.remove();
        }
        if (closed > 0) {
            Harbor.LOGGER.info("Harbor — {} monde(s)-radeau déchargé(s), {} poignée(s) encore ouverte(s).",
                    closed, HANDLES.size());
        }
    }

    /** nombre de mondes-radeau dont on détient encore la poignée Fantasy. */
    public static int openRaftWorlds() { return HANDLES.size(); }

    /**
     * Nombre de mondes {@code harbor:raft/*} RÉELLEMENT vivants côté serveur
     * (donc tickés dans {@code tickWorlds}). Sert de contre-mesure au compteur
     * {@link #openRaftWorlds()} : tout écart = poignée perdue, monde qu'aucun
     * appel à {@link #unloadEmpty} ne pourra plus fermer.
     */
    public static int liveRaftWorlds(MinecraftServer srv) {
        int n = 0;
        for (ServerWorld w : srv.getWorlds()) {
            Identifier id = w.getRegistryKey().getValue();
            if (id.getNamespace().equals("harbor") && id.getPath().startsWith("raft/")) n++;
        }
        return n;
    }

    /** le monde-radeau privé d'un joueur (pour l'aperçu 3D de /raft). */
    public static ServerWorld raftWorldOf(UUID owner) {
        return server == null ? null : raftWorld(server, owner);
    }

    /** position du radeau d'un joueur (pont), ou null s'il n'en a pas encore. */
    public static BlockPos home(UUID owner) {
        return RAFTS.get(owner);
    }

    /**
     * Compat : l'ancien code de génération appelait ceci pour réserver les
     * parcelles de la spirale. Il n'y a plus de spirale (mondes isolés) → jamais
     * réservé. Conservé pour ne pas casser les appels existants.
     */
    public static boolean nearPlot(int x, int z, int r) {
        return false;
    }

    // ── bordure de monde privée, proportionnelle au temps de jeu ────────

    /** taille de base (blocs) d'une bordure de raft flambant neuf. */
    private static final double BORDER_BASE = 50.0;

    /** plafond dur : le radeau reste un espace privé borné, pas une carte infinie. */
    private static final double BORDER_MAX = 2000.0;

    /** durée (ms) de la transition douce quand la bordure grandit en live. */
    private static final long BORDER_GROW_MS = 6000L;

    /**
     * Recalcule et applique la taille de la bordure de monde du raft de
     * {@code owner}, dans {@code world}. {@code plOrNull} peut être null lors
     * d'un scan (joueur hors-ligne) — dans ce cas on ne peut pas relire le
     * temps de jeu à jour, donc on ne touche à rien (la bordure reprendra sa
     * taille exacte à la prochaine connexion, via {@code createAndSend}).
     *
     * <p>Formule : {@code 50 + heures_jouées * 4}, plafonnée à 2000 blocs —
     * ≈54 blocs à 1h, ≈146 à 24h, ≈450 à 100h, plafond atteint vers 500h.
     * « Plus on joue, plus le radeau s'agrandit », sans jamais devenir absurde.</p>
     */
    /** ré-applique la bordure du joueur SUR-LE-CHAMP (récompense de quête
     *  Territoire) — uniquement s'il est dans son monde-radeau, sinon la
     *  prochaine arrivée l'appliquera. */
    public static void refreshBorder(ServerPlayerEntity pl) {
        ServerWorld w = pl.getServerWorld();
        var dim = w.getRegistryKey().getValue();
        if (dim.getNamespace().equals("harbor") && dim.getPath().startsWith("raft/")) {
            try {
                UUID owner = UUID.fromString(dim.getPath().substring("raft/".length()));
                applyBorder(w, owner, pl);
            } catch (IllegalArgumentException ignored) { }
        }
    }

    private static void applyBorder(ServerWorld world, UUID owner, ServerPlayerEntity plOrNull) {
        if (world == null || plOrNull == null) return;   // pas de temps de jeu fiable sans le joueur
        long playTicks = plOrNull.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(Stats.PLAY_TIME));
        double hours = playTicks / 72_000.0;
        // ARRONDI AU BLOC : la taille exacte bougerait de ~5 mm par scan (100 t),
        // donc « changement » permanent → paquet + log toutes les 5 s. Par pas
        // entiers, la bordure grandit d'un bloc toutes les ~15 min de jeu.
        // temps de jeu + labo + QUÊTES TERRITOIRE (pilier 3 : la bordure se
        // gagne, et chaque gain est annoncé au moment de la réclamation).
        double size = Math.floor(Math.min(BORDER_MAX,
                Math.max(BORDER_BASE, BORDER_BASE + hours * 4.0 + Lab.borderBonus(owner)
                        + QuestLine.borderBonus(owner))));

        WorldBorder border = world.getWorldBorder();
        BlockPos h = home(owner);
        double cx = h != null ? h.getX() : 0, cz = h != null ? h.getZ() : 0;
        boolean changed = false;
        // PERF : setCenter notifie les listeners (paquet broadcast) même à valeur
        // identique — on ne le rappelle que si le centre a réellement bougé.
        if (border.getCenterX() != cx || border.getCenterZ() != cz) { border.setCenter(cx, cz); changed = true; }

        // comparer à la CIBLE d'interpolation, pas à la taille instantanée : en
        // pleine transition, getSize() diffère forcément de la cible.
        if (border.getSizeLerpTarget() != size) {
            // bordure encore à sa taille par défaut vanilla (~6e7, monde tout juste
            // ouvert) : premier réglage, posé direct sans transition.
            if (border.getSize() > BORDER_MAX * 2) {
                border.setSize(size);
            } else {
                border.interpolateSize(border.getSize(), size, BORDER_GROW_MS);
            }
            changed = true;
        }
        if (!changed) return;

        // VANILLA NE SYNCHRONISE JAMAIS CETTE BORDURE AU CLIENT : le
        // WorldBorderSyncer (MinecraftServer.createWorlds) n'écoute que la bordure
        // de l'OVERWORLD, et PlayerManager.sendWorldInfo (join + changement de
        // dimension) envoie toujours WorldBorderInitializeS2CPacket(overworld).
        // Pour une dimension runtime Fantasy, l'envoi est donc à NOTRE charge.
        for (ServerPlayerEntity p : world.getPlayers()) sendBorder(world, p);
        Harbor.LOGGER.info("Harbor — bordure raft {} : centre ({}, {}), taille {}",
                owner, (int) cx, (int) cz, (long) size);
    }

    /** pousse l'état de bordure du monde donné au client (paquet d'init complet,
     *  couvre taille, centre et transition en cours). Voir applyBorder : sans cet
     *  envoi explicite, le client garde la bordure de l'overworld. */
    private static void sendBorder(ServerWorld world, ServerPlayerEntity pl) {
        pl.networkHandler.sendPacket(new WorldBorderInitializeS2CPacket(world.getWorldBorder()));
    }

    // ── création / retour ─────────────────────────────────────────────
    private static void createAndSend(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        ServerWorld world = raftWorld(server, id);
        applyBorder(world, id, pl);   // (re)pose la bordure à chaque arrivée sur le raft (créé ou existant)

        BlockPos raft = RAFTS.get(id);
        boolean created = false;

        if (raft == null) {
            // premier raft : posé à l'origine du monde privé, AU-DESSUS de la surface.
            world.getChunk(0, 0);   // gen plate instantanée d'un unique chunk
            // pont à eau+2 : 1 bloc d'AIR entre la surface et les planches — le pont
            // n'affleure jamais, le joueur ne réapparaît jamais les pieds dans l'eau.
            int deckY = waterSurfaceY(world, 0, 0) + 2;
            raft = new BlockPos(0, deckY, 0);
            buildStarterRaft(world, raft);
            RAFTS.put(id, raft);
            created = true;
            save();
        } else {
            // raft existant : migration des Y trop bas sauvegardés (pont noyé)
            raft = fixSubmergedRaft(world, id, raft);
        }

        BlockPos spawn = raft.add(0, 1, 0);
        pl.teleport(world, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        // APRÈS le TP : le changement de dimension vient de renvoyer au client la
        // bordure de l'OVERWORLD (sendWorldInfo) — on rétablit celle du raft.
        sendBorder(world, pl);
        pl.setSpawnPoint(world.getRegistryKey(), spawn, 0, true, false);
        world.spawnParticles(ParticleTypes.SPLASH, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5,
                30, 1.5, 0.4, 1.5, 0.1);
        if (created) {
            pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 50, 12));
            pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§b⚓ TON RAFT")));
            pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                    Text.literal("§fSurvis, agrandis, prends la mer.")));
            world.playSound(null, spawn, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
                    SoundCategory.PLAYERS, 0.7f, 1.2f);
            Notify.info(pl, Text.literal("§7Ton harpon est dans le coffre. §b/raft§7 pour rentrer, "
                    + "§b/raft inviter <joueur>§7 pour recevoir un ami."));
        } else {
            pl.sendMessage(Text.literal("§b⚓ De retour sur ton raft."), true);
        }
    }

    /**
     * Y du bloc d'eau de SURFACE à (x,z) — sonde depuis le haut du monde.
     * world.getSeaLevel() vaut -63 en dur sur ce générateur plat (bug vanilla,
     * ignore le preset) : inutilisable, d'où la sonde. Si la colonne est
     * obstruée par du solide avant l'eau (blocs du raft), repli sur la surface
     * connue de l'océan plat ({@link #OCEAN_SURFACE_Y} = premier Y d'air).
     */
    private static int waterSurfaceY(ServerWorld world, int x, int z) {
        for (int y = world.getTopY() - 1; y >= world.getBottomY(); y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (world.getFluidState(p).isIn(FluidTags.WATER)) return y;
            if (world.getBlockState(p).isSolidBlock(world, p)) break;
        }
        return OCEAN_SURFACE_Y - 1;
    }

    /**
     * MIGRATION « raft noyé » : les rafts sauvegardés avant le correctif de la
     * sonde (harbor_rafts.json) peuvent avoir un pont AU niveau ou SOUS la
     * surface — le joueur réapparaissait dans l'eau. Choix le plus SÛR : on ne
     * touche JAMAIS aux blocs existants (constructions du joueur) ; on remonte
     * simplement le point d'apparition sur le bloc solide émergé le plus haut
     * de la zone du pont (5×5). Si rien n'émerge (raft détruit/englouti), on
     * rebâtit un raft de départ propre au-dessus de la surface.
     */
    private static BlockPos fixSubmergedRaft(ServerWorld world, UUID id, BlockPos raft) {
        world.getChunk(raft.getX() >> 4, raft.getZ() >> 4);   // sonde sur chunk chargé
        int waterY = waterSurfaceY(world, raft.getX(), raft.getZ());
        if (raft.getY() > waterY) return raft;   // pont émergé : rien à faire
        BlockPos best = null;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int y = waterY + 12; y > waterY; y--) {   // du haut vers la surface
                    BlockPos p = new BlockPos(raft.getX() + dx, y, raft.getZ() + dz);
                    if (world.getBlockState(p).isSolidBlock(world, p)) {
                        if (best == null || y > best.getY()) best = p;
                        break;
                    }
                }
            }
        }
        BlockPos fixed = best;
        if (fixed == null) {
            fixed = new BlockPos(raft.getX(), waterY + 2, raft.getZ());
            buildStarterRaft(world, fixed);
        }
        RAFTS.put(id, fixed);
        save();
        Harbor.LOGGER.info("Harbor — raft de {} rehaussé : {} → {}", id, raft.getY(), fixed.getY());
        return fixed;
    }

    /** rejoindre le radeau d'un hôte — UNIQUEMENT si on fait partie de son équipage. */
    private static int visit(ServerCommandSource src, String name) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        for (Map.Entry<UUID, String> e : NAMES.entrySet()) {
            if (!e.getValue().equalsIgnoreCase(name)) continue;
            UUID owner = e.getKey();
            if (owner.equals(pl.getUuid())) { createAndSend(pl); return 1; }
            var crew = MEMBERS.get(owner);
            if (crew == null || !crew.contains(pl.getUuid())) {
                src.sendError(Text.literal("Tu n'es pas invité sur le radeau de « " + name + " »."));
                return 0;
            }
            BlockPos h = RAFTS.get(owner);
            if (h == null) { src.sendError(Text.literal(name + " n'a pas encore de radeau.")); return 0; }
            ServerWorld w = raftWorld(server, owner);
            h = fixSubmergedRaft(w, owner, h);   // l'invité non plus n'arrive pas dans l'eau
            BlockPos dst = h.add(0, 1, 0);
            pl.teleport(w, dst.getX() + 0.5, dst.getY(), dst.getZ() + 0.5, 0, 0);
            sendBorder(w, pl);   // même correctif que createAndSend : vanilla vient
                                 // de renvoyer la bordure de l'overworld au client
            pl.sendMessage(Text.literal("§b⚓ Sur le radeau de §f" + e.getValue()), true);
            return 1;
        }
        src.sendError(Text.literal("Joueur « " + name + " » inconnu."));
        return 0;
    }

    // ── le raft de départ : coque 7×7 aux coins cassés, pontons, plat-bord en
    // escaliers, mât + voile, gouvernail, coffre kit + feu. 100 % DÉTERMINISTE
    // (aucun aléatoire) : fixSubmergedRaft et l'aperçu 3D s'y retrouvent toujours.
    // CONTRAT PRÉSERVÉ : pont à c.y (= eau + 2), spawn debout en c+(0,1,0), la
    // sonde 5×5 de fixSubmergedRaft (dx,dz ∈ [-2,2]) ne voit QUE le pont — aucun
    // bloc PLEIN au-dessus du pont dans cette zone (coffre/feu/lanterne/gouvernail
    // ne sont pas des full-cubes ; table de craft et tonneau sont hors zone).
    private static void buildStarterRaft(ServerWorld world, BlockPos c) {
        var oak = Blocks.OAK_PLANKS.getDefaultState();
        var spruce = Blocks.SPRUCE_PLANKS.getDefaultState();
        var cornerLog = Blocks.STRIPPED_SPRUCE_LOG.getDefaultState();
        var pontoon = Blocks.SPRUCE_LOG.getDefaultState().with(Properties.AXIS, Direction.Axis.Z);

        // PONT RECTANGULAIRE 7×7 (choix DA du patron : une plateforme franche, pas
        // une coque arrondie). Chêne, bande centrale sapin, les 4 coins en rondins
        // écorcés pour marquer la charpente.
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                boolean corner = Math.abs(dx) == 3 && Math.abs(dz) == 3;
                world.setBlockState(c.add(dx, 0, dz), corner ? cornerLog : (dz == 0 ? spruce : oak));
            }
        }

        // PONTONS de rondins sous le pont (y-1 = juste au-dessus de l'eau), sur
        // toute la longueur du rectangle : la plateforme repose visiblement dessus.
        for (int dz = -3; dz <= 3; dz++) {
            world.setBlockState(c.add(-2, -1, dz), pontoon);
            world.setBlockState(c.add(2, -1, dz), pontoon);
        }

        // MÂT à la poupe : rondin de sapin + deux pans de voile en laine, la
        // lanterne de mouillage accrochée au pied. Tout à dz=3 → hors sonde 5×5.
        for (int dy = 1; dy <= 5; dy++) {
            world.setBlockState(c.add(0, dy, 3), Blocks.SPRUCE_LOG.getDefaultState());
        }
        for (int dy = 2; dy <= 4; dy++) {
            world.setBlockState(c.add(-1, dy, 3), Blocks.WHITE_WOOL.getDefaultState());
            world.setBlockState(c.add(1, dy, 3), Blocks.WHITE_WOOL.getDefaultState());
        }
        // GOUVERNAIL (bloc décor du mod) devant le mât, roue face à la proue
        world.setBlockState(c.add(1, 1, 2), HarborBlocks.HELM.getDefaultState()
                .with(Properties.HORIZONTAL_FACING, Direction.NORTH));

        // meubles : coffre de départ (contenu inchangé), feu de camp, lanterne,
        // table de craft et tonneau déportés sur les rallonges (hors sonde 5×5)
        world.setBlockState(c.add(2, 1, 2), Blocks.OAK_FENCE.getDefaultState());
        world.setBlockState(c.add(2, 2, 2), Blocks.LANTERN.getDefaultState());
        world.setBlockState(c.add(-2, 1, 2), Blocks.CAMPFIRE.getDefaultState());
        world.setBlockState(c.add(-3, 1, 0), Blocks.CRAFTING_TABLE.getDefaultState());
        world.setBlockState(c.add(3, 1, 0), Blocks.BARREL.getDefaultState());
        // garde-corps de proue (passage central libre)
        world.setBlockState(c.add(-1, 1, -3), Blocks.SPRUCE_FENCE.getDefaultState());
        world.setBlockState(c.add(1, 1, -3), Blocks.SPRUCE_FENCE.getDefaultState());
        world.setBlockState(c.add(-2, 1, -3), Blocks.SPRUCE_FENCE.getDefaultState());
        world.setBlockState(c.add(2, 1, -3), Blocks.SPRUCE_FENCE.getDefaultState());
        BlockPos chest = c.add(-2, 1, -2);
        world.setBlockState(chest, Blocks.CHEST.getDefaultState()
                .with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
        if (world.getBlockEntity(chest) instanceof ChestBlockEntity ch) {
            ch.setStack(11, new ItemStack(HarborBlocks.HARPOON));
            ch.setStack(13, new ItemStack(Items.BREAD, 12));
            ch.setStack(15, new ItemStack(Items.OAK_PLANKS, 32));
            ch.setStack(22, new ItemStack(Items.WOODEN_AXE));
        }
    }

    // ── persistance ───────────────────────────────────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_rafts.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        JsonObject rafts = new JsonObject();
        for (Map.Entry<UUID, BlockPos> e : RAFTS.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("x", e.getValue().getX());
            o.addProperty("y", e.getValue().getY());
            o.addProperty("z", e.getValue().getZ());
            o.addProperty("name", NAMES.getOrDefault(e.getKey(), "?"));
            var members = MEMBERS.get(e.getKey());
            if (members != null && !members.isEmpty()) {
                var arr = new com.google.gson.JsonArray();
                for (UUID m : members) arr.add(m.toString());
                o.add("members", arr);
            }
            rafts.add(e.getKey().toString(), o);
        }
        root.add("rafts", rafts);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde rafts impossible", e);
        }
    }

    // ── équipage & interface /raft ─────────────────────────────────────

    /** nombre de membres invités sur le raft — accès externe (Achievements). */
    public static int crewSize(UUID owner) { return MEMBERS.getOrDefault(owner, java.util.Set.of()).size(); }

    // ══ PROTECTION DES RADEAUX ════════════════════════════════════════════
    // Avant : AUCUN contrôle. Toute personne arrivant par /raft visiter — ou
    // simplement restée sur place — pouvait casser le radeau entier et vider
    // les coffres. Inviter quelqu'un revenait à lui donner les pleins droits,
    // et un joueur kické pendant qu'il était hors ligne se reconnectait
    // toujours à l'intérieur, sans plus faire partie de l'équipage.

    /** propriétaire d'un monde-radeau, ou null si ce n'en est pas un. */
    public static UUID ownerOf(ServerWorld w) {
        if (w == null) return null;
        Identifier id = w.getRegistryKey().getValue();
        if (!"harbor".equals(id.getNamespace()) || !id.getPath().startsWith("raft/")) return null;
        try {
            return UUID.fromString(id.getPath().substring(5));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** true si ce joueur a le droit de MODIFIER le monde où il se trouve. */
    public static boolean mayBuild(PlayerEntity pl, ServerWorld w) {
        UUID owner = ownerOf(w);
        if (owner == null) return true;                       // pas un radeau
        UUID me = pl.getUuid();
        if (owner.equals(me)) return true;                    // chez soi
        if (pl instanceof ServerPlayerEntity sp && sp.hasPermissionLevel(2)) return true;
        return MEMBERS.getOrDefault(owner, java.util.Set.of()).contains(me);
    }

    /** enregistre les garde-fous ; appelé depuis {@link #init()}. */
    private static void initProtection() {
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
                (world, player, pos, state, be) -> {
                    if (!(world instanceof ServerWorld sw)) return true;
                    if (mayBuild(player, sw)) return true;
                    deny(player);
                    return false;
                });

        // couvre la POSE de blocs ET l'ouverture des conteneurs : les deux
        // passent par l'usage d'un item/bloc côté serveur.
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register(
                (player, world, hand, hit) -> {
                    if (world.isClient() || !(world instanceof ServerWorld sw)) {
                        return net.minecraft.util.ActionResult.PASS;
                    }
                    if (mayBuild(player, sw)) return net.minecraft.util.ActionResult.PASS;
                    deny(player);
                    return net.minecraft.util.ActionResult.FAIL;
                });
    }

    private static void deny(PlayerEntity pl) {
        if (pl instanceof ServerPlayerEntity sp) {
            Notify.action(sp, net.minecraft.text.Text.literal(
                    "§c⚓ Tu n'es pas de cet équipage — lecture seule ici."));
        }
    }

    /** envoie l'état du raft au joueur → le client ouvre l'écran /raft. */
    private static void sendUi(ServerPlayerEntity pl) {
        var members = MEMBERS.getOrDefault(pl.getUuid(), java.util.Set.of());
        java.util.List<String> memberNames = new java.util.ArrayList<>();
        for (UUID m : members) memberNames.add(NAMES.getOrDefault(m, "?"));
        java.util.List<String> friends = new java.util.ArrayList<>();
        for (var e : MEMBERS.entrySet()) {
            if (e.getValue().contains(pl.getUuid())) {
                friends.add(NAMES.getOrDefault(e.getKey(), "?"));
            }
        }
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(pl,
                new gg.echelon.harbor.network.RaftCrewPayload(
                        RAFTS.containsKey(pl.getUuid()), memberNames, friends));
        RaftPreview.send(pl);   // + la structure du radeau pour la miniature 3D
    }

    private static int invite(ServerCommandSource src, String name) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        ServerPlayerEntity target = server.getPlayerManager().getPlayer(name);
        if (target == null) {
            src.sendFeedback(() -> Text.literal("§c✖ " + name + " n'est pas en ligne."), false);
            return 0;
        }
        if (target.getUuid().equals(pl.getUuid())) return 0;
        MEMBERS.computeIfAbsent(pl.getUuid(), k -> new java.util.HashSet<>()).add(target.getUuid());
        save();
        src.sendFeedback(() -> Text.literal("§a⚓ " + name + " rejoint ton équipage !"), false);
        target.sendMessage(Text.literal("§b⚓ " + pl.getGameProfile().getName()
                + " t'a invité sur son radeau — §f/raft visiter " + pl.getGameProfile().getName()
                + " §bpour le rejoindre."));
        sendUi(pl);
        return 1;
    }

    private static int kick(ServerCommandSource src, String name) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        var members = MEMBERS.get(pl.getUuid());
        if (members != null) {
            // renvoie l'invité chez lui s'il est actuellement sur MON radeau
            ServerWorld mine = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, raftDimId(pl.getUuid())));
            java.util.Iterator<UUID> it = members.iterator();
            while (it.hasNext()) {
                UUID m = it.next();
                if (!name.equalsIgnoreCase(NAMES.getOrDefault(m, ""))) continue;
                it.remove();
                ServerPlayerEntity guest = server.getPlayerManager().getPlayer(m);
                if (guest != null && mine != null && guest.getServerWorld() == mine) {
                    createAndSend(guest);   // le renvoie sur son propre radeau
                }
            }
            save();
        }
        src.sendFeedback(() -> Text.literal("§7" + name + " a quitté l'équipage."), false);
        sendUi(pl);
        return 1;
    }

    private static void load() {
        RAFTS.clear();
        NAMES.clear();
        MEMBERS.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject rafts = root.getAsJsonObject("rafts");
            if (rafts == null) return;
            int skipped = 0;
            for (String key : rafts.keySet()) {
                // TOLÉRANCE ANCIEN FORMAT : une entrée illisible (écrite par une
                // version antérieure du mod) ne doit jamais faire échouer le
                // chargement des autres. On la saute, on la journalise, et le
                // joueur concerné se verra regénérer un raft de départ neuf à sa
                // prochaine visite. Aucun fichier n'est effacé ni réécrit ici.
                try {
                    JsonObject o = rafts.getAsJsonObject(key);
                    UUID id = UUID.fromString(key);
                    RAFTS.put(id, new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()));
                    if (o.has("name")) NAMES.put(id, o.get("name").getAsString());
                    if (o.has("members")) {
                        var set = new java.util.HashSet<UUID>();
                        for (var el : o.getAsJsonArray("members")) set.add(UUID.fromString(el.getAsString()));
                        MEMBERS.put(id, set);
                    }
                } catch (Exception ex) {
                    skipped++;
                    Harbor.LOGGER.warn("Harbor — entrée de raft illisible ignorée ({}) : {}", key, ex.toString());
                }
            }
            if (skipped > 0) {
                Harbor.LOGGER.warn("Harbor — {} entrée(s) de raft ignorée(s) (ancien format). "
                        + "harbor_rafts.json est conservé tel quel.", skipped);
            }
            Harbor.LOGGER.info("Harbor — {} raft(s) chargés.", RAFTS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement rafts impossible", e);
        }
    }
}
