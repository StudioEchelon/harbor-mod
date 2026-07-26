package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : ouvre l'écran /vote avec le compteur du joueur. */
public record VoteDataPayload(int votes) implements CustomPayload {

    public static final Id<VoteDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "vote_data"));

    public static final PacketCodec<RegistryByteBuf, VoteDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarInt(p.votes),
            buf -> new VoteDataPayload(buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
