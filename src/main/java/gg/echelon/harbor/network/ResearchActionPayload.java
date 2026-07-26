package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur l'ARBRE DE RECHERCHE (Phase 5).
 * <ul>
 *   <li>0 = rafraîchir (rouvre l'écran) ;</li>
 *   <li>1 = débloquer le PROCHAIN nœud de la branche {@code a} (paie PR + coûts).</li>
 * </ul>
 */
public record ResearchActionPayload(byte op, int a) implements CustomPayload {

    public static final Id<ResearchActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "research_action"));

    public static final PacketCodec<RegistryByteBuf, ResearchActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.a); },
            buf -> new ResearchActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
