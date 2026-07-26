package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** S2C : état complet des portails de donjon (position, nom, difficulté, charge d'ouverture). */
public record PortalSyncPayload(List<Entry> portals) implements CustomPayload {

    public record Entry(BlockPos pos, float yaw, String name, byte difficulty, float charge) {}

    public static final Id<PortalSyncPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "portal_sync"));

    public static final PacketCodec<RegistryByteBuf, PortalSyncPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.portals.size());
                for (Entry e : p.portals) {
                    buf.writeBlockPos(e.pos);
                    buf.writeFloat(e.yaw);
                    buf.writeString(e.name);
                    buf.writeByte(e.difficulty);
                    buf.writeFloat(e.charge);
                }
            },
            buf -> {
                int n = buf.readVarInt();
                List<Entry> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Entry(buf.readBlockPos(), buf.readFloat(), buf.readString(),
                            buf.readByte(), buf.readFloat()));
                }
                return new PortalSyncPayload(list);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
