package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/** C2S : action console offshore — 0 = récolter, 1 = améliorer. */
public record OffshoreActionPayload(BlockPos pos, byte op) implements CustomPayload {

    public static final Id<OffshoreActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "offshore_action"));

    public static final PacketCodec<RegistryByteBuf, OffshoreActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeBlockPos(p.pos); buf.writeByte(p.op); },
            buf -> new OffshoreActionPayload(buf.readBlockPos(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
