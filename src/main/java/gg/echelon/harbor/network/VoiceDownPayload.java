package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/** S2C : trame audio d'un joueur proche — volume déjà calculé par le serveur
 *  (atténuation distance), flag "sous l'eau" pour l'étouffement client. */
public record VoiceDownPayload(UUID sender, String name, float volume, boolean underwater,
                               byte[] data) implements CustomPayload {

    public static final Id<VoiceDownPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voice_down"));

    public static final PacketCodec<RegistryByteBuf, VoiceDownPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeUuid(p.sender);
                buf.writeString(p.name);
                buf.writeFloat(p.volume);
                buf.writeBoolean(p.underwater);
                buf.writeByteArray(p.data);
            },
            buf -> new VoiceDownPayload(buf.readUuid(), buf.readString(), buf.readFloat(),
                    buf.readBoolean(), buf.readByteArray(1024)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
