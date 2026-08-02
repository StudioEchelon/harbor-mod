package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : le joueur clique dans l'onglet BOUTIQUE du portefeuille. {@code offerId}
 * vide = simple demande de rafraîchissement, sinon id d'offre du catalogue
 * {@code PremiumShop.OFFERS} (ex. {@code vip_30}).
 *
 * <p>Purement déclaratif : le serveur RE-VÉRIFIE tout (offre connue, état du
 * grade, prix, solde — débit atomique via {@code CoinZ.trySpend}). L'id est
 * borné à 32 caractères par le codec.</p>
 */
public record PremiumShopBuyPayload(String offerId) implements CustomPayload {

    public static final Id<PremiumShopBuyPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "premium_shop_buy"));

    public static final PacketCodec<RegistryByteBuf, PremiumShopBuyPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeString(p.offerId, 32),
            buf -> new PremiumShopBuyPayload(buf.readString(32)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
