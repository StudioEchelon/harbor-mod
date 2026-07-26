package gg.echelon.harbor.game;

import gg.echelon.harbor.network.VoiceDownPayload;
import gg.echelon.harbor.network.VoiceUpPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

/**
 * VOIX DE PROXIMITÉ HARBOR — maison, zéro dépendance : le client capture le
 * micro (µ-law 16 kHz), le serveur relaie aux joueurs dans un rayon de
 * 48 blocs avec volume selon la distance. Sous l'eau : voix étouffée.
 */
public final class VoiceRelay {

    public static final double RANGE = 48.0;

    private VoiceRelay() {}

    public static void init() {
        PayloadTypeRegistry.playC2S().register(VoiceUpPayload.ID, VoiceUpPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(VoiceDownPayload.ID, VoiceDownPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(VoiceUpPayload.ID, (payload, ctx) -> {
            ServerPlayerEntity from = ctx.player();
            boolean water = from.isSubmergedInWater();

            // dans un SALON : la voix va aux membres, peu importe la distance
            VoiceRooms.Room room = VoiceRooms.roomOf(from.getUuid());
            if (room != null) {
                for (java.util.UUID id : room.members) {
                    if (id.equals(from.getUuid())) continue;
                    ServerPlayerEntity to = from.getServer().getPlayerManager().getPlayer(id);
                    if (to == null) continue;
                    ServerPlayNetworking.send(to, new VoiceDownPayload(from.getUuid(),
                            from.getGameProfile().getName(), 1.0f, water, payload.data()));
                }
                return;
            }

            // sinon : proximité classique
            for (ServerPlayerEntity to : PlayerLookup.world(from.getServerWorld())) {
                if (to == from) continue;
                double d = to.distanceTo(from);
                if (d > RANGE) continue;
                float vol = (float) (1.0 - d / RANGE);
                vol = vol * vol * (3 - 2 * vol);   // smoothstep : chute douce en bord de zone
                ServerPlayNetworking.send(to, new VoiceDownPayload(from.getUuid(),
                        from.getGameProfile().getName(), vol, water, payload.data()));
            }
        });
    }
}
