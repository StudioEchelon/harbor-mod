package gg.echelon.harbor.game;

import gg.echelon.harbor.network.ChatBubblePayload;
import gg.echelon.harbor.network.EmotePayload;
import gg.echelon.harbor.network.EmoteShowPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Emotes façon Clash Royale + bulles de chat au-dessus des têtes : le serveur
 * relaie aux joueurs dans un rayon de 64 blocs (émetteur inclus, pour la F5).
 */
public final class Emotes {

    public static final int COUNT = 8;
    private static final double RANGE = 64.0;
    private static final Map<UUID, Long> LAST = new HashMap<>();   // anti-spam 1,2 s

    private Emotes() {}

    public static void init() {
        PayloadTypeRegistry.playC2S().register(EmotePayload.ID, EmotePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(EmoteShowPayload.ID, EmoteShowPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(ChatBubblePayload.ID, ChatBubblePayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(EmotePayload.ID, (payload, ctx) -> {
            ServerPlayerEntity from = ctx.player();
            if (payload.id() < 0 || payload.id() >= COUNT) return;
            long now = from.getServerWorld().getTime();
            Long last = LAST.get(from.getUuid());
            if (last != null && now - last < 24) return;
            LAST.put(from.getUuid(), now);
            EmoteShowPayload out = new EmoteShowPayload(from.getUuid(), payload.id());
            for (ServerPlayerEntity to : PlayerLookup.world(from.getServerWorld())) {
                if (to.distanceTo(from) <= RANGE) ServerPlayNetworking.send(to, out);
            }
        });
    }

    /** appelé par le chat (canaux global/proche) : bulle au-dessus de la tête. */
    public static void chatBubble(ServerPlayerEntity from, String msg) {
        if (msg.length() > 200) msg = msg.substring(0, 200) + "…";
        ChatBubblePayload out = new ChatBubblePayload(from.getUuid(), msg);
        for (ServerPlayerEntity to : PlayerLookup.world(from.getServerWorld())) {
            if (to.distanceTo(from) <= RANGE) ServerPlayNetworking.send(to, out);
        }
    }
}
