package gg.echelon.harbor.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Difficulty;
import net.minecraft.world.World;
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
     * PLAFOND UNIQUE de la taille d'un radeau — référencé par la voile
     * ({@link Sail}), le voyage ({@link BlockSail}), l'aperçu 3D
     * ({@link RaftPreview}) et l'édition en mer
     * ({@link gg.echelon.harbor.entity.RaftEntity}).
     */
    public static final int MAX_RAFT_BLOCKS = 10_000;

    /** plafond de COMPTAGE du flood-fill (cf. {@link BlockSail}). */
    public static final int COUNT_CEILING = MAX_RAFT_BLOCKS * 3;

    /** budget de pose/démolition par tick serveur lors d'un départ/arrivée. */
    public static final int BLOCKS_PER_TICK = 800;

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
    private static final Map<UUID, RuntimeWorldHandle> HANDLES = new HashMap<>();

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

        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) ->
                NAMES.put(handler.player.getUuid(), handler.player.getGameProfile().getName()));

        // déchargement des mondes vides : événementiel (à la déconnexion), pas de scan par tick.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> unloadEmpty(srv));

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
        var it = HANDLES.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            ServerWorld w = e.getValue().asWorld();
            if (w == null || w.getPlayers().isEmpty()) {
                try { e.getValue().unload(); } catch (Exception ex) {
                    Harbor.LOGGER.warn("Déchargement monde-radeau échoué", ex);
                }
                it.remove();
            }
        }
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

    /** appelé à l'ancrage : le « chez-moi » suit le raft (dans le monde privé). */
    public static void setHome(UUID owner, BlockPos pos) {
        if (RAFTS.containsKey(owner)) {
            RAFTS.put(owner, pos);
            save();
        }
    }

    // ── création / retour ─────────────────────────────────────────────
    private static void createAndSend(ServerPlayerEntity pl) {
        UUID id = pl.getUuid();
        ServerWorld world = raftWorld(server, id);

        // voyage à blocs en cours ? → TP sur le pont (dans le monde du joueur)
        BlockPos sailing = BlockSail.position(id);
        if (sailing != null) {
            pl.teleport(world, sailing.getX() + 0.5, sailing.getY() + 2.2, sailing.getZ() + 0.5, 0, 0);
            pl.sendMessage(Text.literal("§b⚓ De retour à bord — en pleine mer !"), true);
            return;
        }

        BlockPos raft = RAFTS.get(id);
        boolean created = false;

        if (raft == null) {
            // premier raft : posé à l'origine du monde privé, sur la surface de l'eau.
            world.getChunk(0, 0);   // gen plate instantanée d'un unique chunk
            BlockPos probe = null;
            int from = world.getSeaLevel() + 2;
            for (int y = Math.min(from, world.getTopY() - 1); y >= world.getBottomY(); y--) {
                BlockPos p = new BlockPos(0, y, 0);
                if (world.getFluidState(p).isIn(FluidTags.WATER)) { probe = p; break; }
                if (world.getBlockState(p).isSolidBlock(world, p)) break;
            }
            int deckY = probe != null ? probe.getY() + 1 : world.getSeaLevel() + 1;
            raft = new BlockPos(0, deckY, 0);
            buildStarterRaft(world, raft);
            RAFTS.put(id, raft);
            created = true;
            save();
        }

        BlockPos spawn = raft.add(0, 1, 0);
        pl.teleport(world, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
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
            pl.sendMessage(Text.literal("§7Ton harpon est dans le coffre. §b/raft§7 pour rentrer, "
                    + "§b/raft inviter <joueur>§7 pour recevoir un ami."), false);
        } else {
            pl.sendMessage(Text.literal("§b⚓ De retour sur ton raft."), true);
        }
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
            BlockPos dst = h.add(0, 1, 0);
            pl.teleport(w, dst.getX() + 0.5, dst.getY(), dst.getZ() + 0.5, 0, 0);
            pl.sendMessage(Text.literal("§b⚓ Sur le radeau de §f" + e.getValue()), true);
            return 1;
        }
        src.sendError(Text.literal("Joueur « " + name + " » inconnu."));
        return 0;
    }

    // ── le raft de départ : 5×5 chêne, coins en rondins, coffre kit + feu ──
    private static void buildStarterRaft(ServerWorld world, BlockPos c) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                world.setBlockState(c.add(dx, 0, dz), corner
                        ? Blocks.OAK_LOG.getDefaultState()
                        : Blocks.OAK_PLANKS.getDefaultState());
            }
        }
        for (int[] pp : new int[][]{{-2, -2}, {-2, 2}, {2, -2}, {2, 2}}) {
            world.setBlockState(c.add(pp[0], -1, pp[1]), Blocks.OAK_LOG.getDefaultState());
        }
        for (int dx = -1; dx <= 1; dx++) {
            world.setBlockState(c.add(dx, 1, -2), Blocks.OAK_FENCE.getDefaultState());
        }
        world.setBlockState(c.add(2, 1, 2), Blocks.OAK_FENCE.getDefaultState());
        world.setBlockState(c.add(2, 2, 2), Blocks.LANTERN.getDefaultState());
        world.setBlockState(c.add(-2, 1, 2), Blocks.CAMPFIRE.getDefaultState());
        world.setBlockState(c.add(2, 1, -2), Blocks.CRAFTING_TABLE.getDefaultState());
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
            Files.writeString(file(), root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde rafts impossible", e);
        }
    }

    // ── équipage & interface /raft ─────────────────────────────────────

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
            for (String key : rafts.keySet()) {
                JsonObject o = rafts.getAsJsonObject(key);
                UUID id = UUID.fromString(key);
                RAFTS.put(id, new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()));
                if (o.has("name")) NAMES.put(id, o.get("name").getAsString());
                if (o.has("members")) {
                    var set = new java.util.HashSet<UUID>();
                    for (var el : o.getAsJsonArray("members")) set.add(UUID.fromString(el.getAsString()));
                    MEMBERS.put(id, set);
                }
            }
            Harbor.LOGGER.info("Harbor — {} raft(s) chargés.", RAFTS.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement rafts impossible", e);
        }
    }
}
