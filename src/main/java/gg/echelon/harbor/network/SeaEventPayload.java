package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : événement marin (0 = vague scélérate, 1 = maelström). */
public record SeaEventPayload(byte type, double x, double z, float dirX, float dirZ, int durationTicks)
        implements CustomPayload {

    public static final Id<SeaEventPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "sea_event"));

    public static final PacketCodec<RegistryByteBuf, SeaEventPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.type);
                buf.writeDouble(p.x); buf.writeDouble(p.z);
                buf.writeFloat(p.dirX); buf.writeFloat(p.dirZ);
                buf.writeVarInt(p.durationTicks);
            },
            buf -> new SeaEventPayload(buf.readByte(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
