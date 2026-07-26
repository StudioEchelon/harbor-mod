package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur l'écran COMPTOIR (Phase 3).
 * <ul>
 *   <li>0 = rafraîchir ;</li>
 *   <li>1 = déposer/vendre TOUT le cargo porté (le serveur re-vérifie la
 *       proximité d'un terminal HarborOS avant de créditer).</li>
 * </ul>
 */
public record ComptoirActionPayload(byte op) implements CustomPayload {

    public static final Id<ComptoirActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "comptoir_action"));

    public static final PacketCodec<RegistryByteBuf, ComptoirActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByte(p.op),
            buf -> new ComptoirActionPayload(buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
