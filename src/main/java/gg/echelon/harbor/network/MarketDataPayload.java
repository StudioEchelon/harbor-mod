package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : état du marché (annonces HDV + crédits à réclamer). Prix boutique =
 * calculés client (déterministes).
 *
 * <p>Champs ajoutés pour l'écran HDV (rétro-compatibles : les anciens écrans
 * n'utilisent que {@code listings}/{@code credits}) :</p>
 * <ul>
 *   <li>{@code coinz} — solde CoinZ du destinataire, pour griser un achat
 *       impayable SANS aller-retour serveur ;</li>
 *   <li>{@code history} — ses derniers achats à l'HDV (onglet « Mes achats ») ;</li>
 *   <li>{@code hdv} — le paquet ouvre l'écran HDV plutôt que la boutique.</li>
 * </ul>
 */
public record MarketDataPayload(List<Listing> listings, int credits,
                                long coinz, List<Purchase> history, boolean hdv)
        implements CustomPayload {

    public record Listing(int id, ItemStack stack, int price, String seller, boolean mine) {}

    /** une ligne d'historique d'achat (objet acquis, prix payé, vendeur). */
    public record Purchase(ItemStack stack, int price, String seller) {}

    public static final Id<MarketDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "market_data"));

    public static final PacketCodec<RegistryByteBuf, MarketDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.listings.size());
                for (Listing l : p.listings) {
                    buf.writeVarInt(l.id);
                    ItemStack.PACKET_CODEC.encode(buf, l.stack);
                    buf.writeVarInt(l.price);
                    buf.writeString(l.seller);
                    buf.writeBoolean(l.mine);
                }
                buf.writeVarInt(p.credits);
                buf.writeVarLong(p.coinz);
                buf.writeVarInt(p.history.size());
                for (Purchase h : p.history) {
                    ItemStack.PACKET_CODEC.encode(buf, h.stack);
                    buf.writeVarInt(h.price);
                    buf.writeString(h.seller);
                }
                buf.writeBoolean(p.hdv);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Listing> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Listing(buf.readVarInt(), ItemStack.PACKET_CODEC.decode(buf),
                            buf.readVarInt(), buf.readString(), buf.readBoolean()));
                }
                int credits = buf.readVarInt();
                long coinz = buf.readVarLong();
                int hn = buf.readVarInt();
                List<Purchase> hist = new ArrayList<>(hn);
                for (int i = 0; i < hn; i++) {
                    hist.add(new Purchase(ItemStack.PACKET_CODEC.decode(buf),
                            buf.readVarInt(), buf.readString()));
                }
                return new MarketDataPayload(list, credits, coinz, hist, buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
