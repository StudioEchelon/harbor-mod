package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/** S2C : état du marché (annonces HDV + crédits à réclamer). Prix boutique = calculés client (déterministes). */
public record MarketDataPayload(List<Listing> listings, int credits) implements CustomPayload {

    public record Listing(int id, ItemStack stack, int price, String seller, boolean mine) {}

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
            },
            buf -> {
                int n = buf.readVarInt();
                List<Listing> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Listing(buf.readVarInt(), ItemStack.PACKET_CODEC.decode(buf),
                            buf.readVarInt(), buf.readString(), buf.readBoolean()));
                }
                return new MarketDataPayload(list, buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
