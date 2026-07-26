package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action sur le REGISTRE DES VOYAGES (Phase 2).
 * <ul>
 *   <li>0 = rafraîchir (rouvre l'écran registre) ;</li>
 *   <li>1 = accepter le contrat {@code a} (paie le permis en CoinZ) ;</li>
 *   <li>2 = relancer les 3 contrats affichés (reroll, coût CoinZ) ;</li>
 *   <li>3 = abandonner le contrat actif {@code a} ;</li>
 *   <li>4 = débloquer la carte de la zone suivante (coût CoinZ + jauge).</li>
 * </ul>
 */
public record VoyagesActionPayload(byte op, int a) implements CustomPayload {

    public static final Id<VoyagesActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "voyages_action"));

    public static final PacketCodec<RegistryByteBuf, VoyagesActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.a); },
            buf -> new VoyagesActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
