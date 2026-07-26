package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur l'écran des PALIERS DE COQUE (Phase 3).
 * <ul>
 *   <li>0 = rafraîchir (rouvre/renvoie l'état) ;</li>
 *   <li>1 = améliorer d'un palier (le serveur re-vérifie coût CoinZ + gate réputation).</li>
 * </ul>
 */
public record HullActionPayload(byte op) implements CustomPayload {

    public static final Id<HullActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "hull_action"));

    public static final PacketCodec<RegistryByteBuf, HullActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByte(p.op),
            buf -> new HullActionPayload(buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
