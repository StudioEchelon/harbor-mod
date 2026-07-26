package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/** C2S : poser (0) ou casser (1) un bloc virtuel sur un raft en mer. */
public record RaftEditPayload(int entityId, BlockPos local, byte action) implements CustomPayload {

    public static final Id<RaftEditPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "raft_edit"));

    public static final PacketCodec<RegistryByteBuf, RaftEditPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.entityId);
                buf.writeByte(p.local.getX()); buf.writeByte(p.local.getY()); buf.writeByte(p.local.getZ());
                buf.writeByte(p.action);
            },
            buf -> new RaftEditPayload(buf.readVarInt(),
                    new BlockPos(buf.readByte(), buf.readByte(), buf.readByte()), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
