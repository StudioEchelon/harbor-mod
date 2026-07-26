package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : temps de jeu (ticks) pour le menu /rang côté client. */
public record RankDataPayload(long ticks) implements CustomPayload {

    public static final Id<RankDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "rank_data"));

    public static final PacketCodec<RegistryByteBuf, RankDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarLong(p.ticks),
            buf -> new RankDataPayload(buf.readVarLong()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
