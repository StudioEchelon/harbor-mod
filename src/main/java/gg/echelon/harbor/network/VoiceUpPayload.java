package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : trame audio du micro (µ-law 16 kHz mono, ~20 ms). */
public record VoiceUpPayload(byte[] data) implements CustomPayload {

    public static final Id<VoiceUpPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voice_up"));

    public static final PacketCodec<RegistryByteBuf, VoiceUpPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByteArray(p.data),
            buf -> new VoiceUpPayload(buf.readByteArray(1024)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
