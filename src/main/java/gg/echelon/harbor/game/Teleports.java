package gg.echelon.harbor.game;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import gg.echelon.harbor.network.TpRequestPayload;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * TÉLÉPORTATION ENTRE JOUEURS façon Harbor — fidèle à la philosophie
 * « on ne se rejoint que sur invitation » :
 * <ul>
 *   <li>/tpa &lt;joueur&gt; — je demande à venir chez lui ;</li>
 *   <li>/tpahere &lt;joueur&gt; — je lui demande de venir chez moi ;</li>
 *   <li>/tpaccept [joueur], /tpdeny [joueur] — il répond.</li>
 * </ul>
 * La demande arrive chez le destinataire en PANNEAU SDF (tête + rang + compte à
 * rebours + raccourcis Y/N) via {@link TpRequestPayload} ; la logique et les
 * permissions restent 100 % serveur. Tout est cross-dimension (chaque joueur a
 * son propre monde-radeau) : on stocke et on restaure la dimension.
 *
 * <p>Fournit aussi /back (retour au dernier point avant TP ou mort), /rtp
 * (aléatoire dans SON océan, borné) et les /tp /tphere modérateur (op).</p>
 */
public final class Teleports {

    private static final int EXPIRE_TICKS = 900;   // 45 s

    private record Back(String dim, double x, double y, double z, float yaw, float pitch) {}

    private static final class Request {
        final UUID from;
        final byte kind;   // 0 = tpa (demandeur vient), 1 = tpahere (destinataire vient)
        long expireTick;
        Request(UUID from, byte kind, long expireTick) { this.from = from; this.kind = kind; this.expireTick = expireTick; }
    }

    /** demandes en attente, indexées par destinataire (dernière en tête). */
    private static final Map<UUID, Deque<Request>> PENDING = new HashMap<>();
    private static final Map<UUID, Back> BACK = new HashMap<>();
    private static MinecraftServer server;

    private Teleports() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(TpRequestPayload.ID, TpRequestPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

        // /back après une mort : on mémorise l'endroit du décès
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayerEntity pl) recordBack(pl);
        });

        // expiration des demandes — tick gaté (aucun scan à vide)
        Perf.tick("teleports", srv -> {
            if (PENDING.isEmpty()) return;
            long now = srv.getOverworld().getTime();
            var it = PENDING.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                Deque<Request> q = e.getValue();
                boolean changed = q.removeIf(r -> r.expireTick <= now);
                if (q.isEmpty()) {
                    it.remove();
                    ServerPlayerEntity target = srv.getPlayerManager().getPlayer(e.getKey());
                    if (target != null && changed) ServerPlayNetworking.send(target, TpRequestPayload.dismiss());
                }
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) -> {
            dispatcher.register(literal("tpa").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> ask(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur"), (byte) 0))));
            dispatcher.register(literal("tpahere").then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                    .executes(ctx -> ask(ctx.getSource().getPlayer(),
                            StringArgumentType.getString(ctx, "joueur"), (byte) 1))));
            dispatcher.register(literal("tpaccept")
                    .executes(ctx -> answer(ctx.getSource().getPlayer(), null, true))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> answer(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur"), true))));
            dispatcher.register(literal("tpdeny")
                    .executes(ctx -> answer(ctx.getSource().getPlayer(), null, false))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> answer(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur"), false))));
            dispatcher.register(literal("back").executes(ctx -> back(ctx.getSource().getPlayer())));
            // /rtp retiré (demande user)

            // ── modérateur (op) ──
            dispatcher.register(literal("tp").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.TP))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> modTp(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur"), false))));
            dispatcher.register(literal("tphere").requires(gg.echelon.harbor.game.perms.Perms.req(gg.echelon.harbor.game.perms.PermNodes.TP))
                    .then(argument("joueur", StringArgumentType.word()).suggests(Suggest.PLAYERS)
                            .executes(ctx -> modTp(ctx.getSource().getPlayer(),
                                    StringArgumentType.getString(ctx, "joueur"), true))));
        });
    }

    /** mémorise la position actuelle du joueur comme point de /back. */
    public static void recordBack(ServerPlayerEntity pl) {
        if (pl == null) return;
        BACK.put(pl.getUuid(), new Back(pl.getServerWorld().getRegistryKey().getValue().toString(),
                pl.getX(), pl.getY(), pl.getZ(), pl.getYaw(), pl.getPitch()));
    }

    // ── demandes de TP ──────────────────────────────────────────────────
    private static int ask(ServerPlayerEntity from, String name, byte kind) {
        if (from == null) return 0;
        // kind 0 (tpa) = le demandeur se déplacera : cargo lourd → interdit
        if (kind == 0 && Cargo.blocksTeleport(from)) return 0;
        ServerPlayerEntity to = server.getPlayerManager().getPlayer(name);
        if (to == null || to == from) {
            Notices.toast(from, "⚑", "toast.harbor.tp.offline", name, Notices.RED);
            return 0;
        }
        long expire = server.getOverworld().getTime() + EXPIRE_TICKS;
        PENDING.computeIfAbsent(to.getUuid(), k -> new ArrayDeque<>())
                .addFirst(new Request(from.getUuid(), kind, expire));

        Ranks.Rank r = Ranks.rank(from.getUuid());
        ServerPlayNetworking.send(to, new TpRequestPayload(from.getGameProfile().getName(),
                r.icon(), r.name(), r.color() | 0xFF000000, EXPIRE_TICKS / 20, kind, false));
        to.getServerWorld().playSound(null, to.getBlockPos(),
                SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), SoundCategory.PLAYERS, 0.6f, 1.6f);
        Notices.toast(from, "➤", "toast.harbor.tp.sent", to.getGameProfile().getName(), Notices.TEAL);
        return 1;
    }

    private static int answer(ServerPlayerEntity target, String fromName, boolean accept) {
        if (target == null) return 0;
        Deque<Request> q = PENDING.get(target.getUuid());
        if (q == null || q.isEmpty()) {
            Notices.toast(target, "⚑", "toast.harbor.tp.norequest", Notices.RED);
            return 0;
        }
        Request req = null;
        if (fromName == null) {
            req = q.peekFirst();
        } else {
            for (Request r : q) {
                ServerPlayerEntity f = server.getPlayerManager().getPlayer(r.from);
                if (f != null && f.getGameProfile().getName().equalsIgnoreCase(fromName)) { req = r; break; }
            }
        }
        if (req == null) {
            Notices.toast(target, "⚑", "toast.harbor.tp.norequest", Notices.RED);
            return 0;
        }
        q.remove(req);
        if (q.isEmpty()) PENDING.remove(target.getUuid());
        ServerPlayNetworking.send(target, TpRequestPayload.dismiss());

        ServerPlayerEntity from = server.getPlayerManager().getPlayer(req.from);
        if (from == null) {
            Notices.toast(target, "⚑", "toast.harbor.tp.offline", "", Notices.RED);
            return 0;
        }
        if (!accept) {
            Notices.toast(from, "✖", "toast.harbor.tp.denied", target.getGameProfile().getName(), Notices.RED);
            Notices.toast(target, "✖", "toast.harbor.tp.youdenied", from.getGameProfile().getName(), Notices.GOLD);
            return 1;
        }
        // ACCEPT — kind 0 : le demandeur vient chez le destinataire ; kind 1 : l'inverse.
        ServerPlayerEntity mover = req.kind == 0 ? from : target;
        ServerPlayerEntity dest = req.kind == 0 ? target : from;
        if (Cargo.blocksTeleport(mover)) return 0;   // cargo lourd : pas de TP, on rentre à la voile
        recordBack(mover);
        mover.teleport(dest.getServerWorld(), dest.getX(), dest.getY(), dest.getZ(),
                dest.getYaw(), dest.getPitch());
        dest.getServerWorld().spawnParticles(net.minecraft.particle.ParticleTypes.PORTAL,
                dest.getX(), dest.getY() + 1, dest.getZ(), 30, 0.5, 0.8, 0.5, 0.1);
        dest.getServerWorld().playSound(null, dest.getBlockPos(),
                SoundEvents.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.6f, 1.1f);
        Notices.toast(from, "⚓", "toast.harbor.tp.done", Notices.GREEN);
        Notices.toast(target, "⚓", "toast.harbor.tp.done", Notices.GREEN);
        return 1;
    }

    // ── /back ───────────────────────────────────────────────────────────
    private static int back(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        if (Cargo.blocksTeleport(pl)) return 0;   // cargo lourd : le retour se fait à la voile
        // confort : réservé aux membres gradés (grade >= 1) ou staff
        if (!gg.echelon.harbor.game.perms.Perms.comfortGate(pl)) return 0;
        Back b = BACK.get(pl.getUuid());
        if (b == null) {
            Notices.toast(pl, "⚑", "toast.harbor.back.none", Notices.RED);
            return 0;
        }
        ServerWorld w = Rafts.worldById(server, Identifier.of(b.dim()));
        if (w == null) {
            Notices.toast(pl, "⚑", "toast.harbor.home.lostworld", Notices.RED);
            return 0;
        }
        recordBack(pl);   // permet un aller-retour
        pl.teleport(w, b.x(), b.y(), b.z(), b.yaw(), b.pitch());
        w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_ENDERMAN_TELEPORT,
                SoundCategory.PLAYERS, 0.6f, 0.9f);
        Notices.toast(pl, "↩", "toast.harbor.back.done", Notices.TEAL);
        return 1;
    }

    // ── /rtp : aléatoire dans SON océan (plat) — rayon borné ─────────────
    private static int rtp(ServerPlayerEntity pl) {
        if (pl == null) return 0;
        ServerWorld w = pl.getServerWorld();
        if (!Rafts.isSeaWorld(w)) {
            Notices.toast(pl, "⚑", "toast.harbor.rtp.notsea", Notices.RED);
            return 0;
        }
        var rng = w.getRandom();
        double angle = rng.nextDouble() * Math.PI * 2;
        double radius = 200 + rng.nextDouble() * 1300;   // borne : océan plat, pas de perte à l'infini
        int x = (int) (Math.cos(angle) * radius);
        int z = (int) (Math.sin(angle) * radius);
        w.getChunk(x >> 4, z >> 4);   // gen plate instantanée
        int y = w.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
        y = Math.max(y, Rafts.seaSurfaceY(w));   // getSeaLevel = -63 sur les générateurs plats
        recordBack(pl);
        pl.teleport(w, x + 0.5, y, z + 0.5, pl.getYaw(), pl.getPitch());
        w.spawnParticles(net.minecraft.particle.ParticleTypes.SPLASH, x + 0.5, y, z + 0.5,
                30, 1.2, 0.3, 1.2, 0.1);
        w.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_DOLPHIN_JUMP,
                SoundCategory.PLAYERS, 0.6f, 1.1f);
        Notices.toast(pl, "🧭", "toast.harbor.rtp.done", Notices.TEAL);
        return 1;
    }

    // ── modérateur ──────────────────────────────────────────────────────
    private static int modTp(ServerPlayerEntity op, String name, boolean here) {
        if (op == null) return 0;
        ServerPlayerEntity other = server.getPlayerManager().getPlayer(name);
        if (other == null) {
            Notices.toast(op, "⚑", "toast.harbor.tp.offline", name, Notices.RED);
            return 0;
        }
        ServerPlayerEntity mover = here ? other : op;
        ServerPlayerEntity dest = here ? op : other;
        recordBack(mover);
        mover.teleport(dest.getServerWorld(), dest.getX(), dest.getY(), dest.getZ(),
                dest.getYaw(), dest.getPitch());
        Notices.toast(op, "⚓", "toast.harbor.tp.done", Notices.GREEN);
        return 1;
    }
}
