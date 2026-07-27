package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action du joueur dans l'écran LOTO.
 * 1 = acheter un ticket (250 CoinZ), 2 = lancer le tirage, 3 = rejouer
 * (repart au lobby, uniquement partie terminée), 0 = re-demander l'état.
 */
public record LotoActionPayload(int action) implements CustomPayload {

    public static final Id<LotoActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "loto_action"));

    public static final PacketCodec<RegistryByteBuf, LotoActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeVarInt(p.action),
            buf -> new LotoActionPayload(buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
