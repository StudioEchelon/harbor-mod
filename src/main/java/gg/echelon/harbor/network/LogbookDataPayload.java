package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : ouvre (ou rafraîchit) le Journal de bord — objectifs accomplis
 * (bitmask), statistiques de mer et état de la récompense quotidienne.
 */
public record LogbookDataPayload(long quests, int distM, int depthM, int krakens, int sharks,
                                 int fish, long playTicks, int streak, boolean canClaim,
                                 int votes) implements CustomPayload {

    public static final Id<LogbookDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "logbook_data"));

    public static final PacketCodec<RegistryByteBuf, LogbookDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeLong(p.quests);
                buf.writeVarInt(p.distM);
                buf.writeVarInt(p.depthM);
                buf.writeVarInt(p.krakens);
                buf.writeVarInt(p.sharks);
                buf.writeVarInt(p.fish);
                buf.writeVarLong(p.playTicks);
                buf.writeVarInt(p.streak);
                buf.writeBoolean(p.canClaim);
                buf.writeVarInt(p.votes);
            },
            buf -> new LogbookDataPayload(buf.readLong(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong(),
                    buf.readVarInt(), buf.readBoolean(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
