package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ouvre la « carte marine » (/warps). Chaque destination = un point sur
 * la carte : nom, dimension (→ pastille de couleur côté client), coordonnées,
 * courte description, et un drapeau {@code reserved} pour épingler spawn/donjons.
 */
public record WarpsDataPayload(List<Entry> warps) implements CustomPayload {

    public record Entry(String name, String dim, int x, int y, int z, boolean reserved, String desc) {}

    public static final Id<WarpsDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "warps_data"));

    public static final PacketCodec<RegistryByteBuf, WarpsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.warps.size());
                for (Entry e : p.warps) {
                    buf.writeString(e.name());
                    buf.writeString(e.dim());
                    buf.writeVarInt(e.x());
                    buf.writeVarInt(e.y());
                    buf.writeVarInt(e.z());
                    buf.writeBoolean(e.reserved());
                    buf.writeString(e.desc());
                }
            },
            buf -> {
                int n = buf.readVarInt();
                List<Entry> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Entry(buf.readString(), buf.readString(), buf.readVarInt(),
                            buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readString()));
                }
                return new WarpsDataPayload(list);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
