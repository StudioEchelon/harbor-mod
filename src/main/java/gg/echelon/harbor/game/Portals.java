package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.network.PortalSyncPayload;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * Portails de donjon : placés par commande, persistés en JSON dans le monde.
 * Un joueur qui reste dans le portail charge son ouverture (~2,5 s) puis est
 * téléporté vers la destination du donjon avec titres + sons + particules.
 */
public final class Portals {

    public static final class Portal {
        public String name;
        public BlockPos pos;
        public float yaw;
        public int difficulty;      // 1..3
        public int dungeonType;     // 0..9 (les 10 donjons pirates)
        public BlockPos dest;       // point d'apparition dans l'arène
        public BlockPos arena;      // centre géométrique de l'arène (spawns des salves)
        public float charge;        // 0..1 (état d'ouverture, synchronisé au client)
        public long cooldownUntil;  // ticks monde : anti re-téléportation immédiate
        public String dim;          // monde du portail (ex. harbor:ocean) — null = overworld
        /** PERF : clé de dimension résolue une fois, pas à chaque tick. */
        transient net.minecraft.registry.RegistryKey<net.minecraft.world.World> dimKey;
    }

    private static ServerWorld worldOf(MinecraftServer srv, Portal p) {
        if (p.dim == null) return srv.getOverworld();
        // PERF : Identifier.of() valide la chaîne et RegistryKey.of() alloue ;
        // les faire 20×/s × nb de portails × nb de joueurs était gratuit-en-apparence
        // mais bien visible au profil. On mémorise la clé sur le portail.
        if (p.dimKey == null) {
            p.dimKey = net.minecraft.registry.RegistryKey.of(
                    net.minecraft.registry.RegistryKeys.WORLD, net.minecraft.util.Identifier.of(p.dim));
        }
        ServerWorld w = srv.getWorld(p.dimKey);
        return w != null ? w : srv.getOverworld();
    }

    private static final List<Portal> LIST = new ArrayList<>();
    private static final int CHARGE_TICKS = 50;
    private static MinecraftServer server;

    private Portals() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        ServerTickEvents.END_SERVER_TICK.register(srv -> Perf.time("portails", () -> tick(srv)));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> LAST_SYNC.remove(handler.player.getUuid()));
        registerCommands();
    }

    // ── boucle ────────────────────────────────────────────────────────
    private static void tick(MinecraftServer srv) {
        if (LIST.isEmpty()) return;   // aucun portail : rien à faire, pas de scan de joueurs
        long time = srv.getOverworld().getTime();

        for (Portal p : LIST) {
            ServerWorld world = worldOf(srv, p);   // chaque portail vit dans SON monde
            Vec3d center = Vec3d.ofCenter(p.pos).add(0, 0.6, 0);
            ServerPlayerEntity inside = null;
            for (ServerPlayerEntity pl : world.getPlayers()) {
                double dx = pl.getX() - center.x, dz = pl.getZ() - center.z;
                if (dx * dx + dz * dz < 1.4 * 1.4 && Math.abs(pl.getY() - p.pos.getY()) < 2.5) {
                    inside = pl;
                    break;
                }
            }

            if (inside != null && time >= p.cooldownUntil && !Dungeons.active(inside)) {
                boolean starting = p.charge <= 0f;
                p.charge = Math.min(1f, p.charge + 1f / CHARGE_TICKS);
                if (starting) {
                    world.playSound(null, p.pos, SoundEvents.BLOCK_BEACON_ACTIVATE,
                            SoundCategory.BLOCKS, 0.9f, 1.35f);
                }
                if (time % 8 == 0) {
                    world.playSound(null, p.pos, SoundEvents.BLOCK_RESPAWN_ANCHOR_CHARGE,
                            SoundCategory.BLOCKS, 0.5f, 0.7f + p.charge * 0.9f);
                }
                if (p.charge >= 1f) {
                    enter(inside, p, world);
                    p.charge = 0f;
                    p.cooldownUntil = time + 100;
                }
            } else {
                p.charge = Math.max(0f, p.charge - 1f / 20f);
            }
        }

        // sync léger : chaque joueur reçoit les portails de SON monde, toutes les 3 ticks.
        // PERF : la charge ne bouge QUE quand quelqu'un est dans un portail — donc
        // 99 % du temps le paquet est identique au précédent. On déduplique par
        // signature : plus de broadcast 6,7 Hz d'un payload inchangé.
        if (time % 3 == 0) {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                List<PortalSyncPayload.Entry> entries = new ArrayList<>();
                // le monde entre dans la signature : changer de dimension force un renvoi
                long sig = pl.getServerWorld().getRegistryKey().getValue().hashCode();
                for (Portal p : LIST) {
                    if (worldOf(srv, p) != pl.getServerWorld()) continue;
                    entries.add(new PortalSyncPayload.Entry(p.pos, p.yaw, p.name, (byte) p.difficulty, p.charge));
                    sig = sig * 31 + p.pos.hashCode();
                    sig = sig * 31 + Float.floatToRawIntBits(p.charge);
                }
                Long prev = LAST_SYNC.get(pl.getUuid());
                if (prev != null && prev == sig) continue;
                LAST_SYNC.put(pl.getUuid(), sig);
                ServerPlayNetworking.send(pl, new PortalSyncPayload(entries));
            }
        }
    }

    /** signature du dernier PortalSyncPayload envoyé à chaque joueur (dédup). */
    private static final java.util.Map<java.util.UUID, Long> LAST_SYNC = new java.util.HashMap<>();

    /** un joueur qui change de monde doit recevoir la liste de son nouveau monde. */
    public static void invalidate(java.util.UUID player) { LAST_SYNC.remove(player); }

    // ── entrée dans le donjon ─────────────────────────────────────────
    private static void enter(ServerPlayerEntity pl, Portal p, ServerWorld world) {
        if (p.dest == null) {
            pl.sendMessage(Text.literal("§c⚓ Ce portail n'est relié à aucun donjon. §7(/portail dest " + p.name + ")"), false);
            world.playSound(null, p.pos, SoundEvents.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.8f, 0.7f);
            return;
        }

        // INSTANCE PAR JOUEUR : l'arène du portail n'est plus qu'un point
        // d'ancrage. Dungeons.begin() réserve une emprise propre au joueur,
        // la creuse et l'y téléporte — deux joueurs qui franchissent le même
        // portail en même temps ne partagent plus la salle (ni les salves, ni
        // le boss, ni le coffre). Le pré-contrôle évite d'allumer la mise en
        // scène pour rien quand le plafond d'instances est atteint.
        if (!Dungeons.hasRoom(pl)) return;

        world.spawnParticles(ParticleTypes.REVERSE_PORTAL,
                p.pos.getX() + 0.5, p.pos.getY() + 1.2, p.pos.getZ() + 0.5, 90, 0.5, 1.0, 0.5, 0.12);
        world.playSound(null, p.pos, SoundEvents.BLOCK_END_PORTAL_SPAWN, SoundCategory.BLOCKS, 0.7f, 1.25f);

        BlockPos back = p.pos.offset(net.minecraft.util.math.Direction.fromRotation(p.yaw), 2);
        BlockPos anchor = p.arena != null ? p.arena : p.dest;
        if (!Dungeons.begin(pl, p.name, p.difficulty, anchor, back, p.dungeonType)) return;

        world.spawnParticles(ParticleTypes.REVERSE_PORTAL,
                pl.getX(), pl.getY() + 1.2, pl.getZ(), 90, 0.5, 1.0, 0.5, 0.12);
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_LEVELUP,
                SoundCategory.PLAYERS, 0.7f, 0.9f);

        pl.networkHandler.sendPacket(new TitleFadeS2CPacket(8, 45, 12));
        pl.networkHandler.sendPacket(new TitleS2CPacket(Text.literal("§b⚔ DONJON ⚔")));
        pl.networkHandler.sendPacket(new SubtitleS2CPacket(
                Text.literal("§f" + p.name.toUpperCase() + "  §6" + "✦".repeat(Math.max(1, p.difficulty)))));
        var dt = gg.echelon.harbor.game.DungeonTypes.ALL[p.dungeonType];
        pl.sendMessage(Text.literal("§6☠ " + dt.name() + " §7— " + dt.slogan()), false);
    }

    // ── commandes ─────────────────────────────────────────────────────
    private static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(literal("portail")
                        .requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.PORTAL))
                        .then(literal("creer")
                                .then(argument("nom", StringArgumentType.word())
                                        .executes(ctx -> create(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "nom"), 1))
                                        .then(argument("difficulte", IntegerArgumentType.integer(1, 3))
                                                .executes(ctx -> create(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "nom"),
                                                        IntegerArgumentType.getInteger(ctx, "difficulte"))))))
                        .then(literal("dest")
                                .then(argument("nom", StringArgumentType.word())
                                        .executes(ctx -> setDest(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "nom")))))
                        .then(literal("suppr")
                                .then(argument("nom", StringArgumentType.word())
                                        .executes(ctx -> remove(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "nom")))))
                        .then(literal("liste").executes(ctx -> list(ctx.getSource())))));
    }

    /** création programmatique (plateforme donjons du spawn) : arène générée sous le portail. */
    public static void createAt(ServerWorld world, BlockPos pos, String name, int difficulty, int dungeonType) {
        if (byName(name) != null) return;
        Portal p = new Portal();
        p.name = name;
        p.pos = pos;
        p.yaw = 0;
        p.difficulty = difficulty;
        p.dim = world.getRegistryKey().getValue().toString();
        p.dungeonType = Math.floorMod(dungeonType, DungeonTypes.ALL.length);
        int arenaY = Math.max(world.getBottomY() + 12, pos.getY() - 45);
        BlockPos arenaCenter = new BlockPos(pos.getX(), arenaY, pos.getZ());
        p.dest = DungeonBuilder.buildPirate(world, arenaCenter, p.dungeonType);
        p.arena = arenaCenter.up();
        LIST.add(p);
        save();
    }

    private static Portal byName(String name) {
        for (Portal p : LIST) if (p.name.equalsIgnoreCase(name)) return p;
        return null;
    }

    private static int create(ServerCommandSource src, String name, int difficulty) {
        ServerPlayerEntity pl = src.getPlayer();
        if (pl == null) return 0;
        if (byName(name) != null) {
            src.sendError(Text.literal("Un portail « " + name + " » existe déjà."));
            return 0;
        }
        Portal p = new Portal();
        p.name = name;
        p.pos = pl.getBlockPos();
        p.yaw = pl.getYaw();
        p.difficulty = difficulty;
        p.dim = pl.getServerWorld().getRegistryKey().getValue().toString();
        p.dungeonType = Math.abs((p.pos.getX() * 31 + p.pos.getZ() * 17)) % gg.echelon.harbor.game.DungeonTypes.ALL.length;

        // donjon pirate généré automatiquement dans la roche sous le portail,
        // DANS le monde où se trouve le joueur (océan compris)
        int arenaY = Math.max(pl.getWorld().getBottomY() + 12, p.pos.getY() - 45);
        BlockPos arenaCenter = new BlockPos(p.pos.getX(), arenaY, p.pos.getZ());
        p.dest = DungeonBuilder.buildPirate(pl.getServerWorld(), arenaCenter, p.dungeonType);
        p.arena = arenaCenter.up();

        LIST.add(p);
        save();
        final String dname = gg.echelon.harbor.game.DungeonTypes.ALL[p.dungeonType].name();
        src.sendFeedback(() -> Text.literal("§b⚓ Portail « " + name + " » créé (✦" + difficulty
                + ") — §6" + dname + " §bgénéré sous tes pieds."), false);
        return 1;
    }

    private static int setDest(ServerCommandSource src, String name) {
        ServerPlayerEntity pl = src.getPlayer();
        Portal p = byName(name);
        if (pl == null || p == null) {
            src.sendError(Text.literal("Portail introuvable : " + name));
            return 0;
        }
        p.dest = pl.getBlockPos();
        p.arena = pl.getBlockPos();
        save();
        src.sendFeedback(() -> Text.literal("§b⚓ Destination du donjon « " + name + " » fixée ici."), false);
        return 1;
    }

    private static int remove(ServerCommandSource src, String name) {
        Portal p = byName(name);
        if (p == null) {
            src.sendError(Text.literal("Portail introuvable : " + name));
            return 0;
        }
        LIST.remove(p);
        save();
        src.sendFeedback(() -> Text.literal("§7Portail « " + name + " » supprimé."), false);
        return 1;
    }

    private static int list(ServerCommandSource src) {
        if (LIST.isEmpty()) {
            src.sendFeedback(() -> Text.literal("§7Aucun portail. /portail creer <nom> [1-3]"), false);
            return 0;
        }
        for (Portal p : LIST) {
            src.sendFeedback(() -> Text.literal("§b" + p.name + " §7" + p.pos.toShortString()
                    + "  ✦" + p.difficulty + (p.dest == null ? " §c(sans destination)" : " §a→ " + p.dest.toShortString())), false);
        }
        return LIST.size();
    }

    // ── persistance JSON dans le dossier du monde ─────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_portals.json");
    }

    private static void save() {
        if (server == null) return;
        JsonArray arr = new JsonArray();
        for (Portal p : LIST) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.name);
            o.addProperty("x", p.pos.getX()); o.addProperty("y", p.pos.getY()); o.addProperty("z", p.pos.getZ());
            o.addProperty("yaw", p.yaw);
            o.addProperty("diff", p.difficulty);
            o.addProperty("dtype", p.dungeonType);
            if (p.dim != null) o.addProperty("dim", p.dim);
            if (p.dest != null) {
                o.addProperty("dx", p.dest.getX()); o.addProperty("dy", p.dest.getY()); o.addProperty("dz", p.dest.getZ());
            }
            if (p.arena != null) {
                o.addProperty("ax", p.arena.getX()); o.addProperty("ay", p.arena.getY()); o.addProperty("az", p.arena.getZ());
            }
            arr.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("portals", arr);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde portails impossible", e);
        }
    }

    private static void load() {
        LIST.clear();
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonArray arr = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("portals");
            for (var el : arr) {
                JsonObject o = el.getAsJsonObject();
                Portal p = new Portal();
                p.name = o.get("name").getAsString();
                p.pos = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
                p.yaw = o.get("yaw").getAsFloat();
                // CLAMP : la commande borne 1-3, mais un fichier édité/ancien peut
                // porter n'importe quoi — MOB_NAMES[difficulty-1] (Dungeons) sortirait
                // du tableau au spawn de la 1re salve (crash du tick serveur).
                p.difficulty = Math.max(1, Math.min(3, o.get("diff").getAsInt()));
                if (o.has("dtype")) p.dungeonType = Math.floorMod(o.get("dtype").getAsInt(), DungeonTypes.ALL.length);
                // migration : les portails d'avant le champ "dim" ont été posés dans l'océan
                p.dim = o.has("dim") ? o.get("dim").getAsString() : "harbor:ocean";
                if (o.has("dx")) {
                    p.dest = new BlockPos(o.get("dx").getAsInt(), o.get("dy").getAsInt(), o.get("dz").getAsInt());
                }
                if (o.has("ax")) {
                    p.arena = new BlockPos(o.get("ax").getAsInt(), o.get("ay").getAsInt(), o.get("az").getAsInt());
                }
                LIST.add(p);
            }
            Harbor.LOGGER.info("Harbor — {} portail(s) de donjon chargés.", LIST.size());
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement portails impossible", e);
        }
    }
}
