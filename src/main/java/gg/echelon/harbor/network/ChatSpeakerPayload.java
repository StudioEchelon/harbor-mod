package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/**
 * S2C : « ce joueur vient de te parler à proximité » → contour lumineux qui
 * s'estompe autour de son modèle, pour identifier tout de suite qui parle.
 */
public record ChatSpeakerPayload(UUID player) implements CustomPayload {

    public static final Id<ChatSpeakerPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "chat_speaker"));

    public static final PacketCodec<RegistryByteBuf, ChatSpeakerPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeUuid(p.player),
            buf -> new ChatSpeakerPayload(buf.readUuid()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
