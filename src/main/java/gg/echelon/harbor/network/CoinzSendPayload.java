package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : le joueur valide « ENVOYER » dans le portefeuille CoinZ.
 *
 * <p>Purement déclaratif : le serveur RE-VÉRIFIE tout (format du pseudo,
 * existence du destinataire, montant strictement positif, solde suffisant) et
 * délègue le transfert à {@code Economy.pay} — la logique de paiement n'est
 * jamais dupliquée. Le pseudo est borné à 16 caractères par le codec pour
 * qu'un client bricolé ne puisse pas gonfler le paquet.</p>
 */
public record CoinzSendPayload(String target, long amount) implements CustomPayload {

    public static final Id<CoinzSendPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "coinz_send"));

    public static final PacketCodec<RegistryByteBuf, CoinzSendPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.target, 16);
                buf.writeVarLong(p.amount);
            },
            buf -> new CoinzSendPayload(buf.readString(16), buf.readVarLong()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
