package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : catalogue COMPLET de la boutique du serveur ({@code /shop}) + solde.
 * Envoyé UNE seule fois, à l'ouverture de l'écran — les transactions suivantes
 * ne renvoient qu'un {@link ShopResultPayload} (solde + code), pas les ~170
 * articles.
 *
 * <p>On transporte l'<b>identifiant</b> de l'objet, pas un {@code ItemStack} :
 * le catalogue ne contient que des objets nus (aucun composant), donc l'id
 * suffit et le paquet reste minuscule. Le client reconstruit un stack de 1.
 *
 * <p><b>Les prix ne sont là que pour l'affichage.</b> Le serveur les recalcule
 * depuis SON catalogue à chaque transaction — un client modifié qui mentirait
 * sur le prix ne changerait rien.
 */
public record ShopDataPayload(List<Line> lines, long balance) implements CustomPayload {

    /** un article : id d'objet, prix d'achat, prix de vente, catégorie (0..4). */
    public record Line(String itemId, int buy, int sell, byte cat) {}

    public static final Id<ShopDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "shop_data"));

    public static final PacketCodec<RegistryByteBuf, ShopDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.lines.size());
                for (Line l : p.lines) {
                    buf.writeString(l.itemId());
                    buf.writeVarInt(l.buy());
                    buf.writeVarInt(l.sell());
                    buf.writeByte(l.cat());
                }
                buf.writeVarLong(p.balance);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Line> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String id = buf.readString();
                    int buy = buf.readVarInt();
                    int sell = buf.readVarInt();
                    byte cat = buf.readByte();
                    out.add(new Line(id, buy, sell, cat));
                }
                return new ShopDataPayload(out, buf.readVarLong());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
