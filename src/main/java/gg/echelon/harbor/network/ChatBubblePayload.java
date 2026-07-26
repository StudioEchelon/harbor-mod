package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/** S2C : message de chat affiché en bulle au-dessus de la tête de l'émetteur. */
public record ChatBubblePayload(UUID player, String message) implements CustomPayload {

    public static final Id<ChatBubblePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "chat_bubble"));

    public static final PacketCodec<RegistryByteBuf, ChatBubblePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeUuid(p.player); buf.writeString(p.message, 256); },
            buf -> new ChatBubblePayload(buf.readUuid(), buf.readString(256)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
