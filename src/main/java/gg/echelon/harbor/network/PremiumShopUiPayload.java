package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état de l'onglet BOUTIQUE premium du portefeuille {@code /coinz}
 * (dépense des CoinZ en pavillons founder / vip / vip_plus — cf. {@code PremiumShop}).
 *
 * <p>Porte le solde CoinZ, l'état du joueur pour chaque pavillon
 * ({@code 0} = aucun, {@code 1} = temporaire actif — l'expiry epoch ms suit —,
 * {@code 2} = permanent) et un retour ponctuel après un achat
 * ({@code feedbackKey} = clé de traduction, vide = pas de message). Le CATALOGUE
 * (offres/prix) n'est pas transmis : c'est du code partagé
 * ({@code PremiumShop.OFFERS}), le serveur reste seul juge au moment de payer.</p>
 */
public record PremiumShopUiPayload(long coinz, byte founderState, long founderExpiry,
                                   byte vipState, long vipExpiry,
                                   byte vipPlusState, long vipPlusExpiry,
                                   String feedbackKey, String feedbackArg, boolean feedbackOk)
        implements CustomPayload {

    public static final Id<PremiumShopUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "premium_shop_ui"));

    public static final PacketCodec<RegistryByteBuf, PremiumShopUiPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarLong(p.coinz);
                buf.writeByte(p.founderState);
                buf.writeVarLong(p.founderExpiry);
                buf.writeByte(p.vipState);
                buf.writeVarLong(p.vipExpiry);
                buf.writeByte(p.vipPlusState);
                buf.writeVarLong(p.vipPlusExpiry);
                buf.writeString(p.feedbackKey);
                buf.writeString(p.feedbackArg);
                buf.writeBoolean(p.feedbackOk);
            },
            buf -> new PremiumShopUiPayload(
                    buf.readVarLong(),
                    buf.readByte(), buf.readVarLong(),
                    buf.readByte(), buf.readVarLong(),
                    buf.readByte(), buf.readVarLong(),
                    buf.readString(), buf.readString(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
