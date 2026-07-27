package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : « je veux acheter/vendre {@code qty} exemplaires de l'article
 * {@code index} ». <b>Rien ici n'est digne de confiance</b> : le serveur
 * revalide l'index, borne la quantité, recalcule le prix depuis son propre
 * catalogue, vérifie le solde, la place en inventaire et la possession réelle.
 */
public record ShopActionPayload(int index, int qty, boolean sell) implements CustomPayload {

    public static final Id<ShopActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "shop_action"));

    public static final PacketCodec<RegistryByteBuf, ShopActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeVarInt(p.index); buf.writeVarInt(p.qty); buf.writeBoolean(p.sell); },
            buf -> new ShopActionPayload(buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
