package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : action sur les salons vocaux.
 *  op 0 = créer (text=nom, roomId=1 si privé), 1 = rejoindre, 2 = quitter,
 *  3 = inviter (text=pseudo), 4 = rafraîchir. */
public record VoiceRoomActionPayload(byte op, int roomId, String text) implements CustomPayload {

    public static final Id<VoiceRoomActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voice_room_action"));

    public static final PacketCodec<RegistryByteBuf, VoiceRoomActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.op);
                buf.writeVarInt(p.roomId);
                buf.writeString(p.text, 32);
            },
            buf -> new VoiceRoomActionPayload(buf.readByte(), buf.readVarInt(), buf.readString(32)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
