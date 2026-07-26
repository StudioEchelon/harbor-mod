package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : une zone de flammes s'allume (rendu client). */
public record FireZonePayload(double x, double y, double z, int durationTicks) implements CustomPayload {

    public static final Id<FireZonePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "fire_zone"));

    public static final PacketCodec<RegistryByteBuf, FireZonePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeDouble(p.x); buf.writeDouble(p.y); buf.writeDouble(p.z); buf.writeVarInt(p.durationTicks); },
            buf -> new FireZonePayload(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
