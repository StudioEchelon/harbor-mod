package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** S2C : classement Echelonium (top 10 + tes stats). */
public record EcheloniumDataPayload(List<String> names, List<Integer> points, int mine, int myRank)
        implements CustomPayload {

    public static final Id<EcheloniumDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "echelonium_data"));

    public static final PacketCodec<RegistryByteBuf, EcheloniumDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.names.size());
                for (int i = 0; i < p.names.size(); i++) {
                    buf.writeString(p.names.get(i));
                    buf.writeVarInt(p.points.get(i));
                }
                buf.writeVarInt(p.mine);
                buf.writeVarInt(p.myRank);
            },
            buf -> {
                int n = buf.readVarInt();
                List<String> names = new ArrayList<>(n);
                List<Integer> pts = new ArrayList<>(n);
                for (int i = 0; i < n; i++) { names.add(buf.readString()); pts.add(buf.readVarInt()); }
                return new EcheloniumDataPayload(names, pts, buf.readVarInt(), buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
