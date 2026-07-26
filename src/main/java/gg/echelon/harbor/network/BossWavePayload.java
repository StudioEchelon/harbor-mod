package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : le boss déclenche une onde de choc au sol (FX client expansif). */
public record BossWavePayload(double x, double y, double z, byte difficulty) implements CustomPayload {

    public static final Id<BossWavePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "boss_wave"));

    public static final PacketCodec<RegistryByteBuf, BossWavePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeDouble(p.x); buf.writeDouble(p.y); buf.writeDouble(p.z); buf.writeByte(p.difficulty); },
            buf -> new BossWavePayload(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
