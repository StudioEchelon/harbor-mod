package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : action Journal de bord — 0 = réclamer la récompense du jour, 1 = ouvrir le journal. */
public record LogbookActionPayload(int op) implements CustomPayload {

    public static final Id<LogbookActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "logbook_action"));

    public static final PacketCodec<RegistryByteBuf, LogbookActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarInt(p.op),
            buf -> new LogbookActionPayload(buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
