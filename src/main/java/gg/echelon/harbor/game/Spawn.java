package gg.echelon.harbor.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.Blocks;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;
import gg.echelon.harbor.util.SafeIO;

/**
 * Spawn Harbor : ponton fixe du monde océan construit une seule fois
 * (flag persisté), point d'arrivée des nouveaux joueurs et respawn par
 * défaut. /spawn avec warmup 3 s (annulé si mouvement), /warp liste les
 * destinations avec clic-pour-téléporter, /warp donjons → plateforme où
 * les portails de donjon sont posés programmatiquement.
 */
public final class Spawn {

    private static final int WARMUP_TICKS = 60;   // 3 s

    /**
     * POINT D'APPARITION dans la map « Haute Mer » (dimension {@link Rafts#HAUTEMER}).
     * La map EST le spawn : plus de ponton construit par le code. Valeur lue dans
     * le level.dat d'origine de la map = le Port neutre au centre (0, 66, 0) ;
     * on pose l'apparition un bloc au-dessus du sol pour ne pas s'enfoncer.
     * <p>À AJUSTER côté serveur si la map bouge.</p>
     */
    public static final BlockPos SPAWN_POS = new BlockPos(0, 67, 0);

    /** décalage de la plateforme donjons dans la Haute Mer (loin du Port). */
    private static final BlockPos DONJONS_OFFSET = new BlockPos(2000, 100, 2000);

    private static MinecraftServer server;
    private static boolean donjonsBuilt;
    private static BlockPos spawnPos = SPAWN_POS;   // point d'arrivée (Haute Mer)
    private static BlockPos donjonsPos;             // centre de la plateforme donjons
    private static final Set<UUID> SEEN = new HashSet<>();   // joueurs déjà passés

    /** téléportations en attente (warmup) : annulées si le joueur bouge. */
    private static final class Pending {
        long start;
        Vec3d from;
        BlockPos dest;
        String name;
    }
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private Spawn() {}

    public static void init() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> { server = s; load(); buildIfNeeded(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> save());
        Perf.tick("spawn", Spawn::tick);

        // nouveaux joueurs → arrivée au ponton du spawn.
        // BUG FIX « fell out of the world » : vanilla fait TOUJOURS apparaître un
        // nouveau joueur au spawn de l'overworld avant qu'on le téléporte. Le TP
        // était différé via srv.execute() — si le serveur rame (création du monde,
        // chargement de la map Haute Mer), le joueur chutait dans le vide de
        // l'overworld et mourait avant l'exécution de la tâche. On téléporte donc
        // SYNCHRONEMENT (JOIN est déjà sur le thread serveur), et un filet de
        // sécurité dans tick() rattrape tout joueur qui tomberait quand même.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) -> {
            ServerPlayerEntity pl = handler.player;
            if (SEEN.contains(pl.getUuid()) || spawnPos == null) return;
            SEEN.add(pl.getUuid());
            save();
            sendTo(pl, spawnPos);
            pl.sendMessage(Text.literal("§b⚓ Bienvenue sur Harbor ! §7Fais §b/raft§7 pour "
                    + "recevoir ton raft, §b/warp§7 pour voyager."), false);
        });

        // respawn par défaut au ponton (sauf point d'apparition perso : lit/raft)
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (alive || spawnPos == null) return;
            if (newPlayer.getSpawnPointPosition() != null) return;
            sendTo(newPlayer, spawnPos);
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("spawn").executes(ctx -> {
                ServerPlayerEntity pl = ctx.getSource().getPlayer();
                if (pl == null || spawnPos == null) return 0;
                queue(pl, spawnPos, "spawn");
                return 1;
            }));
            // /setspawn (staff) : définit le point d'arrivée = position actuelle
            dispatcher.register(literal("setspawn")
                    .requires(gg.echelon.harbor.game.perms.Perms.req(
                            gg.echelon.harbor.game.perms.PermNodes.WORLD))
                    .executes(ctx -> {
                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null) return 0;
                        spawnPos = pl.getBlockPos();
                        save();
                        try { hautemer().setSpawnPos(spawnPos, pl.getYaw()); } catch (Exception ignored) {}
                        pl.sendMessage(Text.literal("⚓ Spawn défini ici (" + spawnPos.getX() + " "
                                + spawnPos.getY() + " " + spawnPos.getZ() + ").").setStyle(Chat.style(0x54E68A)), false);
                        return 1;
                    }));
            dispatcher.register(literal("warp")
                    .executes(ctx -> {                       // /warp → liste cliquable
                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null) return 0;
                        pl.sendMessage(Text.literal("⚓ Destinations :").setStyle(Chat.style(0x54C8E6)), false);
                        pl.sendMessage(warpLine("⚓ spawn", "Le ponton d'Harbor", "/warp spawn"), false);
                        pl.sendMessage(warpLine("☠ donjons", "Les portails réunis", "/warp donjons"), false);
                        return 1;
                    })
                    .then(literal("spawn").executes(ctx -> {
                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null || spawnPos == null) return 0;
                        queue(pl, spawnPos, "spawn");
                        return 1;
                    }))
                    .then(literal("donjons").executes(ctx -> {
                        ServerPlayerEntity pl = ctx.getSource().getPlayer();
                        if (pl == null || donjonsPos == null) return 0;
                        queue(pl, donjonsPos.up(), "donjons");
                        return 1;
                    })));
        });
    }

    /** ligne de /warp : nom cliquable (RUN_COMMAND) + description. */
    private static MutableText warpLine(String name, String desc, String cmd) {
        return Text.literal("  ▸ ").setStyle(Chat.style(0x445E66))
                .append(Text.literal(name).setStyle(Chat.style(0x5AE68C)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                        .withHoverEvent(new net.minecraft.text.HoverEvent(
                                net.minecraft.text.HoverEvent.Action.SHOW_TEXT,
                                Text.literal("§7Cliquer pour y aller")))))
                .append(Text.literal(" — " + desc).setStyle(Chat.style(0x9AB0C8)));
    }

    // ── warmup 3 s ────────────────────────────────────────────────────
    private static void queue(ServerPlayerEntity pl, BlockPos dest, String name) {
        if (Cargo.blocksTeleport(pl)) return;   // cargo lourd : le retour se fait à la voile
        Pending p = new Pending();
        p.start = server.getOverworld().getTime();
        p.from = pl.getPos();
        p.dest = dest;
        p.name = name;
        PENDING.put(pl.getUuid(), p);
        pl.sendMessage(Text.literal("§7⌛ Téléportation vers §b" + name + "§7 dans 3 s — ne bouge pas."), true);
    }

    private static void tick(MinecraftServer srv) {
        // FILET DE SÉCURITÉ « fell out of the world » : aucun joueur n'a rien à
        // faire dans l'overworld vanilla (tout Harbor vit dans les dimensions
        // harbor:*). S'il y chute sous le bas du monde (spawn raté, TP encore en
        // vol, map absente), on le rattrape avant la mort dans le vide.
        if (srv.getTicks() % 10 == 0) {
            for (ServerPlayerEntity pl : srv.getOverworld().getPlayers()) {
                if (pl.getY() >= srv.getOverworld().getBottomY() + 8) continue;
                ServerWorld hm = hautemer();
                if (hm != null && spawnPos != null) {
                    pl.fallDistance = 0;
                    sendTo(pl, spawnPos);
                    Harbor.LOGGER.warn("Harbor — {} rattrapé dans le vide de l'overworld (y={}).",
                            pl.getGameProfile().getName(), (int) pl.getY());
                }
            }
        }
        if (PENDING.isEmpty()) return;
        long time = srv.getOverworld().getTime();
        var it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            ServerPlayerEntity pl = srv.getPlayerManager().getPlayer(e.getKey());
            if (pl == null) { it.remove(); continue; }
            Pending p = e.getValue();
            if (pl.getPos().squaredDistanceTo(p.from) > 0.02) {   // annulé si mouvement
                pl.sendMessage(Text.literal("§c✖ Téléportation annulée (mouvement)."), true);
                it.remove();
                continue;
            }
            if (time - p.start >= WARMUP_TICKS) {
                it.remove();
                sendTo(pl, p.dest);
            }
        }
    }

    /** téléporte un joueur au spawn de la Haute Mer (réutilisé par {@link Rafts}). */
    public static void sendToSpawn(ServerPlayerEntity pl) {
        sendTo(pl, spawnPos);
    }

    private static ServerWorld hautemer() {
        return server == null ? null : server.getWorld(Rafts.HAUTEMER);
    }

    private static void sendTo(ServerPlayerEntity pl, BlockPos dest) {
        ServerWorld world = hautemer();
        if (world == null) return;
        pl.teleport(world, dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5, 180, 0);
        world.spawnParticles(ParticleTypes.REVERSE_PORTAL,
                dest.getX() + 0.5, dest.getY() + 1, dest.getZ() + 0.5, 40, 0.4, 0.8, 0.4, 0.08);
        world.playSound(null, dest, SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                SoundCategory.PLAYERS, 0.6f, 1.3f);
    }

    /**
     * La map « Haute Mer » EST le spawn : on ne construit plus de ponton. On
     * pose seulement, une fois, la plateforme des portails de donjon, loin du
     * Port pour ne pas écraser la map sauvegardée.
     */
    private static void buildIfNeeded() {
        ServerWorld world = hautemer();
        if (world == null) {
            Harbor.LOGGER.error("Harbor — dimension harbor:hautemer absente : la map de spawn n'est pas installée.");
            return;
        }
        world.setSpawnPos(spawnPos, 180);

        if (!donjonsBuilt) {
            donjonsPos = DONJONS_OFFSET;
            world.getChunk(donjonsPos.getX() >> 4, donjonsPos.getZ() >> 4);
            buildDeck(world, donjonsPos, 9);
            Portals.createAt(world, donjonsPos.add(-5, 1, 0), "donjon1", 1, 0);
            Portals.createAt(world, donjonsPos.add(0, 1, 5), "donjon2", 2, 1);
            Portals.createAt(world, donjonsPos.add(5, 1, 0), "donjon3", 3, 2);
            donjonsBuilt = true;
            Harbor.LOGGER.info("Harbor — plateforme donjons construite en {}.", donjonsPos.toShortString());
        }
        save();
    }

    /** Y du dernier bloc d'eau à la colonne (x,z) — chunk déjà chargé. */
    private static int surfaceY(ServerWorld w, int x, int z) {
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return w.getSeaLevel() - 1;
        for (int y = w.getSeaLevel() + 2; y >= w.getBottomY(); y--) {
            BlockPos p = new BlockPos(x, y, z);
            if (w.getFluidState(p).isIn(FluidTags.WATER)) return y;
            if (w.getBlockState(p).isSolidBlock(w, p)) return y;
        }
        return w.getSeaLevel() - 1;
    }

    /** ponton circulaire : planches + rondins d'angle + lanternes. */
    private static void buildDeck(ServerWorld w, BlockPos c, int r) {
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                if (dx * dx + dz * dz > r * r + 1) continue;
                boolean edge = dx * dx + dz * dz > (r - 1) * (r - 1) + 1;
                w.setBlockState(c.add(dx, 0, dz), edge
                        ? Blocks.SPRUCE_LOG.getDefaultState()
                        : Blocks.OAK_PLANKS.getDefaultState());
                // l'air au-dessus (au cas où une vague/algue traînait)
                w.setBlockState(c.add(dx, 1, dz), Blocks.AIR.getDefaultState());
                w.setBlockState(c.add(dx, 2, dz), Blocks.AIR.getDefaultState());
            }
        }
        // pilotis + lanternes aux 4 points cardinaux du bord
        for (int[] pp : new int[][]{{-r + 1, 0}, {r - 1, 0}, {0, -r + 1}, {0, r - 1}}) {
            BlockPos b = c.add(pp[0], 0, pp[1]);
            w.setBlockState(b.down(), Blocks.SPRUCE_LOG.getDefaultState());
            w.setBlockState(b.up(), Blocks.SPRUCE_FENCE.getDefaultState());
            w.setBlockState(b.up(2), Blocks.LANTERN.getDefaultState());
        }
    }

    // ── persistance JSON dans le dossier du monde ─────────────────────
    private static Path file() {
        return server.getSavePath(WorldSavePath.ROOT).resolve("harbor_spawn.json");
    }

    private static void save() {
        if (server == null) return;
        JsonObject root = new JsonObject();
        // BUG FIX : le point d'arrivée doit SURVIVRE au redémarrage (sinon /setspawn
        // était perdu au reload → spawnPos revenait à la constante SPAWN_POS).
        if (spawnPos != null) {
            root.addProperty("sx", spawnPos.getX());
            root.addProperty("sy", spawnPos.getY());
            root.addProperty("sz", spawnPos.getZ());
        }
        root.addProperty("donjonsBuilt", donjonsBuilt);
        if (donjonsPos != null) {
            root.addProperty("dx", donjonsPos.getX());
            root.addProperty("dy", donjonsPos.getY());
            root.addProperty("dz", donjonsPos.getZ());
        }
        JsonArray seen = new JsonArray();
        for (UUID id : SEEN) seen.add(id.toString());
        root.add("seen", seen);
        try {
            SafeIO.writeString(file(), root.toString());
        } catch (Exception e) {
            Harbor.LOGGER.error("Sauvegarde spawn impossible", e);
        }
    }

    private static void load() {
        SEEN.clear();
        donjonsBuilt = false;
        try {
            Path f = file();
            if (!Files.exists(f)) return;
            JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            // point d'arrivée persisté (défini via /setspawn) — sinon on garde SPAWN_POS.
            if (root.has("sx")) {
                spawnPos = new BlockPos(root.get("sx").getAsInt(),
                        root.get("sy").getAsInt(), root.get("sz").getAsInt());
            }
            donjonsBuilt = root.has("donjonsBuilt") && root.get("donjonsBuilt").getAsBoolean();
            if (root.has("dx")) {
                donjonsPos = new BlockPos(root.get("dx").getAsInt(),
                        root.get("dy").getAsInt(), root.get("dz").getAsInt());
            }
            if (root.has("seen")) {
                for (var el : root.getAsJsonArray("seen")) SEEN.add(UUID.fromString(el.getAsString()));
            }
        } catch (Exception e) {
            Harbor.LOGGER.error("Chargement spawn impossible", e);
        }
    }
}
