package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** S2C : état des donjons — clears par type (10) + top 5 joueurs + tes clears. */
public record DungeonDataPayload(List<Integer> clearsByType, List<String> topNames,
                                 List<Integer> topClears, int myClears) implements CustomPayload {

    public static final Id<DungeonDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "dungeon_data"));

    public static final PacketCodec<RegistryByteBuf, DungeonDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.clearsByType.size());
                for (int c : p.clearsByType) buf.writeVarInt(c);
                buf.writeVarInt(p.topNames.size());
                for (int i = 0; i < p.topNames.size(); i++) {
                    buf.writeString(p.topNames.get(i));
                    buf.writeVarInt(p.topClears.get(i));
                }
                buf.writeVarInt(p.myClears);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Integer> clears = new ArrayList<>(n);
                for (int i = 0; i < n; i++) clears.add(buf.readVarInt());
                int m = buf.readVarInt();
                List<String> names = new ArrayList<>(m);
                List<Integer> tc = new ArrayList<>(m);
                for (int i = 0; i < m; i++) { names.add(buf.readString()); tc.add(buf.readVarInt()); }
                return new DungeonDataPayload(clears, names, tc, buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
