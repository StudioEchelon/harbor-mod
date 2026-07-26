package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : éclair custom dessiné côté client (LightningFx).
 * x/z : point d'impact au niveau de la mer. style : 1..10 (voir LightningFx).
 */
public record LightningPayload(double x, double z, byte style) implements CustomPayload {

    public static final Id<LightningPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "lightning"));

    public static final PacketCodec<RegistryByteBuf, LightningPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeDouble(p.x);
                buf.writeDouble(p.z);
                buf.writeByte(p.style);
            },
            buf -> new LightningPayload(buf.readDouble(), buf.readDouble(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
