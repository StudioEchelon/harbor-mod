package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.block.Block;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** S2C : structure d'un raft-entité (positions relatives + états de blocs). */
public record RaftDataPayload(int entityId, List<BlockPos> rel, List<Integer> stateIds) implements CustomPayload {

    public static final Id<RaftDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "raft_data"));

    public static final PacketCodec<RegistryByteBuf, RaftDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.entityId);
                buf.writeVarInt(p.rel.size());
                for (int i = 0; i < p.rel.size(); i++) {
                    BlockPos r = p.rel.get(i);
                    buf.writeShort(r.getX()); buf.writeShort(r.getY()); buf.writeShort(r.getZ());
                    buf.writeVarInt(p.stateIds.get(i));
                }
            },
            buf -> {
                int id = buf.readVarInt();
                int n = buf.readVarInt();
                List<BlockPos> rel = new ArrayList<>(n);
                List<Integer> st = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    rel.add(new BlockPos(buf.readShort(), buf.readShort(), buf.readShort()));
                    st.add(buf.readVarInt());
                }
                return new RaftDataPayload(id, rel, st);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }

    public static RaftDataPayload of(gg.echelon.harbor.entity.RaftEntity raft) {
        List<Integer> ids = new ArrayList<>(raft.states.size());
        for (var st : raft.states) ids.add(Block.getRawIdFromState(st));
        return new RaftDataPayload(raft.getId(), raft.rel, ids);
    }
}
