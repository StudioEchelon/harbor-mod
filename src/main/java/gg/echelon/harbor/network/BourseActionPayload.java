package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur l'écran BOURSE (Phase 5). {@code n} = quantité demandée
 * (le serveur clampe aux plafonds/jour et aux fonds).
 * <ul>
 *   <li>0 = rafraîchir ;</li>
 *   <li>1 = acheter {@code n} émeraudes ;</li>
 *   <li>2 = vendre toutes les émeraudes en main ;</li>
 *   <li>3 = acheter {@code n} PR ;</li>
 *   <li>4 = convertir {@code n} PR en CoinZ.</li>
 * </ul>
 */
public record BourseActionPayload(byte op, int n) implements CustomPayload {

    public static final Id<BourseActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "bourse_action"));

    public static final PacketCodec<RegistryByteBuf, BourseActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.n); },
            buf -> new BourseActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
