package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** S2C : les UUID de tes coéquipiers de clan (pour le contour + pseudos loin). */
public record ClanMatesPayload(List<UUID> mates) implements CustomPayload {

    public static final Id<ClanMatesPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "clan_mates"));

    public static final PacketCodec<RegistryByteBuf, ClanMatesPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.mates.size());
                for (UUID id : p.mates) buf.writeUuid(id);
            },
            buf -> {
                int n = buf.readVarInt();
                List<UUID> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) out.add(buf.readUuid());
                return new ClanMatesPayload(out);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
