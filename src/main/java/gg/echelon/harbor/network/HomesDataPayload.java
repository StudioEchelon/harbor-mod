package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ouvre le « journal de bord » (/homes). Les ancrages du joueur (nom,
 * dimension, coordonnées) + le plafond de homes selon le rang ({@code limit}).
 */
public record HomesDataPayload(List<Entry> homes, int limit) implements CustomPayload {

    public record Entry(String name, String dim, int x, int y, int z) {}

    public static final Id<HomesDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "homes_data"));

    public static final PacketCodec<RegistryByteBuf, HomesDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.homes.size());
                for (Entry e : p.homes) {
                    buf.writeString(e.name());
                    buf.writeString(e.dim());
                    buf.writeVarInt(e.x());
                    buf.writeVarInt(e.y());
                    buf.writeVarInt(e.z());
                }
                buf.writeVarInt(p.limit);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Entry> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Entry(buf.readString(), buf.readString(),
                            buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));
                }
                return new HomesDataPayload(list, buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
