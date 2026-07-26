package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** S2C : état de l'équipage du raft (→ ouvre l'écran /raft côté client). */
public record RaftCrewPayload(boolean hasRaft, List<String> members, List<String> friendRafts)
        implements CustomPayload {

    public static final Id<RaftCrewPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "raft_crew"));

    public static final PacketCodec<RegistryByteBuf, RaftCrewPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.hasRaft);
                buf.writeVarInt(p.members.size());
                for (String s : p.members) buf.writeString(s, 16);
                buf.writeVarInt(p.friendRafts.size());
                for (String s : p.friendRafts) buf.writeString(s, 16);
            },
            buf -> {
                boolean has = buf.readBoolean();
                int n = buf.readVarInt();
                List<String> members = new ArrayList<>(n);
                for (int i = 0; i < n; i++) members.add(buf.readString(16));
                int f = buf.readVarInt();
                List<String> friends = new ArrayList<>(f);
                for (int i = 0; i < f; i++) friends.add(buf.readString(16));
                return new RaftCrewPayload(has, members, friends);
            });

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
