package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état de la BOURSE (Phase 5) pour l'écran {@code /bourse}. Les taux et
 * plafonds sont fixés serveur et voyagent pour l'affichage ; l'autorité (funds,
 * caps du jour, gate terminal) reste au serveur via {@link BourseActionPayload}.
 *
 * @param open        ouvre l'écran (sinon rafraîchissement sur place)
 * @param balance     solde CoinZ
 * @param pr          Points de Recherche disponibles
 * @param emBuyCost   coût CoinZ d'1 émeraude à l'achat
 * @param emSellGain  gain CoinZ d'1 émeraude à la vente
 * @param prBuyCost   coût CoinZ d'1 PR à l'achat
 * @param prSellGain  gain CoinZ d'1 PR à la conversion
 * @param emBuyLeft   émeraudes encore achetables aujourd'hui
 * @param prBuyLeft   PR encore achetables aujourd'hui
 * @param prSellLeft  PR encore convertibles aujourd'hui
 * @param emeralds    émeraudes en inventaire (aperçu de vente)
 */
public record BourseDataPayload(boolean open, long balance, int pr,
                                int emBuyCost, int emSellGain, int prBuyCost, int prSellGain,
                                int emBuyLeft, int prBuyLeft, int prSellLeft, int emeralds)
        implements CustomPayload {

    public static final Id<BourseDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "bourse_data"));

    public static final PacketCodec<RegistryByteBuf, BourseDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeVarLong(p.balance);
                buf.writeVarInt(p.pr);
                buf.writeVarInt(p.emBuyCost);
                buf.writeVarInt(p.emSellGain);
                buf.writeVarInt(p.prBuyCost);
                buf.writeVarInt(p.prSellGain);
                buf.writeVarInt(p.emBuyLeft);
                buf.writeVarInt(p.prBuyLeft);
                buf.writeVarInt(p.prSellLeft);
                buf.writeVarInt(p.emeralds);
            },
            buf -> new BourseDataPayload(buf.readBoolean(), buf.readVarLong(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
