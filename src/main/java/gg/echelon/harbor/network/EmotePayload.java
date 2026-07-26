package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : le joueur déclenche une emote (roue, touche G). */
public record EmotePayload(byte id) implements CustomPayload {

    public static final Id<EmotePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "emote"));

    public static final PacketCodec<RegistryByteBuf, EmotePayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByte(p.id),
            buf -> new EmotePayload(buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
