package gg.echelon.harbor.game;

import gg.echelon.harbor.network.VoiceRoomActionPayload;
import gg.echelon.harbor.network.VoiceRoomsPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SALONS VOCAUX (le "Discord en jeu") : crée un salon, public ou privé sur
 * invitation — tu parles avec ses membres peu importe la distance. Hors salon,
 * la voix reste en proximité. Les salons vides disparaissent.
 */
public final class VoiceRooms {

    public static final class Room {
        public final int id;
        public String name;
        public boolean isPrivate;
        public UUID owner;
        public final Set<UUID> members = new HashSet<>();
        public final Set<UUID> invited = new HashSet<>();

        Room(int id, String name, boolean isPrivate, UUID owner) {
            this.id = id;
            this.name = name;
            this.isPrivate = isPrivate;
            this.owner = owner;
        }
    }

    private static final Map<Integer, Room> ROOMS = new LinkedHashMap<>();
    private static final Map<UUID, Integer> IN_ROOM = new HashMap<>();
    private static int nextId = 1;

    private VoiceRooms() {}

    /** salon du joueur, ou null (→ proximité). */
    public static Room roomOf(UUID player) {
        Integer id = IN_ROOM.get(player);
        return id == null ? null : ROOMS.get(id);
    }

    public static void init() {
        PayloadTypeRegistry.playS2C().register(VoiceRoomsPayload.ID, VoiceRoomsPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(VoiceRoomActionPayload.ID, VoiceRoomActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(VoiceRoomActionPayload.ID, (payload, ctx) -> {
            ServerPlayerEntity pl = ctx.player();
            switch (payload.op()) {
                case 0 -> create(pl, payload.text(), payload.roomId() == 1);
                case 1 -> join(pl, payload.roomId());
                case 2 -> leave(pl);
                case 3 -> invite(pl, payload.text());
                default -> { }
            }
            syncAll(pl.getServer());
        });

        // déconnexion = quitte le salon
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> {
            IN_ROOM.remove(handler.getPlayer().getUuid());
            forget(handler.getPlayer().getUuid());
            cleanup();
            syncAll(srv);
        });

        // sync périodique légère (nouveaux joueurs, dérives)
        Perf.tick("voice-rooms", srv -> {
            if (srv.getOverworld().getTime() % 100 == 0) syncAll(srv);
        });
    }

    private static void create(ServerPlayerEntity pl, String name, boolean isPrivate) {
        name = name.strip();
        if (name.isEmpty() || name.length() > 24) return;
        if (ROOMS.size() >= 32) {
            pl.sendMessage(Text.literal("§cTrop de salons ouverts."), true);
            return;
        }
        leave(pl);
        Room r = new Room(nextId++, name, isPrivate, pl.getUuid());
        r.members.add(pl.getUuid());
        ROOMS.put(r.id, r);
        IN_ROOM.put(pl.getUuid(), r.id);
        pl.sendMessage(Text.literal("§a🎧 Salon « " + name + " » créé"
                + (isPrivate ? " §7(privé — invite avec le menu)" : "") + "."), true);
    }

    private static void join(ServerPlayerEntity pl, int id) {
        Room r = ROOMS.get(id);
        if (r == null) return;
        if (r.isPrivate && !r.owner.equals(pl.getUuid()) && !r.invited.contains(pl.getUuid())) {
            pl.sendMessage(Text.literal("§cSalon privé — il faut une invitation."), true);
            return;
        }
        leave(pl);
        r.members.add(pl.getUuid());
        IN_ROOM.put(pl.getUuid(), r.id);
        broadcast(pl.getServer(), r, "§7🎧 §f" + pl.getGameProfile().getName() + " §7a rejoint le salon.");
    }

    private static void leave(ServerPlayerEntity pl) {
        Integer id = IN_ROOM.remove(pl.getUuid());
        if (id == null) return;
        Room r = ROOMS.get(id);
        if (r != null) {
            r.members.remove(pl.getUuid());
            broadcast(pl.getServer(), r, "§7🎧 §f" + pl.getGameProfile().getName() + " §7a quitté le salon.");
        }
        cleanup();
    }

    private static void invite(ServerPlayerEntity pl, String targetName) {
        Room r = roomOf(pl.getUuid());
        if (r == null || !r.owner.equals(pl.getUuid())) return;
        ServerPlayerEntity target = pl.getServer().getPlayerManager().getPlayer(targetName);
        if (target == null) {
            pl.sendMessage(Text.literal("§cJoueur introuvable."), true);
            return;
        }
        r.invited.add(target.getUuid());
        pl.sendMessage(Text.literal("§a✉ Invitation envoyée à " + targetName + "."), true);
        target.sendMessage(Text.literal("§b🎧 " + pl.getGameProfile().getName()
                + " §ft'invite dans le salon vocal « " + r.name + " » §7— touche Y pour rejoindre."), false);
    }

    private static void cleanup() {
        for (Iterator<Room> it = ROOMS.values().iterator(); it.hasNext(); ) {
            if (it.next().members.isEmpty()) it.remove();
        }
    }

    private static void broadcast(MinecraftServer srv, Room r, String msg) {
        for (UUID id : r.members) {
            ServerPlayerEntity m = srv.getPlayerManager().getPlayer(id);
            if (m != null) m.sendMessage(Text.literal(msg), true);
        }
    }

    private static void syncAll(MinecraftServer srv) {
        if (srv == null) return;
        List<VoiceRoomsPayload.Room> rooms = new ArrayList<>();
        for (Room r : ROOMS.values()) {
            List<VoiceRoomsPayload.Member> members = new ArrayList<>();
            for (UUID id : r.members) {
                ServerPlayerEntity m = srv.getPlayerManager().getPlayer(id);
                if (m != null) {
                    members.add(new VoiceRoomsPayload.Member(id, m.getGameProfile().getName()));
                }
            }
            rooms.add(new VoiceRoomsPayload.Room(r.id, r.name, r.isPrivate, r.owner, members));
        }
        // PERF : syncAll() est déjà appelé sur CHAQUE événement pertinent
        // (création, join, leave, déconnexion) ; le tick périodique de 5 s n'est
        // qu'un filet de sécurité qui rediffusait jusqu'à 32 salons × leurs
        // membres à tout le monde. Dédup par signature de la liste construite.
        int sig = rooms.hashCode();
        for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
            int mine = IN_ROOM.getOrDefault(pl.getUuid(), -1);
            int full = sig * 31 + mine;
            Integer prev = LAST_SYNC.get(pl.getUuid());
            if (prev != null && prev == full) continue;
            LAST_SYNC.put(pl.getUuid(), full);
            ServerPlayNetworking.send(pl, new VoiceRoomsPayload(rooms, mine));
        }
    }

    /** signature du dernier VoiceRoomsPayload envoyé à chaque joueur (dédup). */
    private static final java.util.Map<UUID, Integer> LAST_SYNC = new java.util.HashMap<>();

    /** un joueur qui part ne doit rien retenir. */
    public static void forget(UUID id) { LAST_SYNC.remove(id); }
}
