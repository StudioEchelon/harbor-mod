package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : issue d'une transaction boutique. Léger exprès — on ne renvoie JAMAIS
 * le catalogue après un achat, seulement le solde faisant autorité (celui du
 * serveur) et un code d'issue pour le retour visuel/sonore.
 *
 * @param balance solde CoinZ APRÈS l'opération (source de vérité)
 * @param code    voir les constantes {@code OK_*} / {@code ERR_*}
 * @param qty     quantité réellement traitée (0 si échec)
 */
public record ShopResultPayload(long balance, byte code, int qty) implements CustomPayload {

    public static final byte OK_BUY = 0;
    public static final byte OK_SELL = 1;
    public static final byte ERR_COINZ = 2;    // solde insuffisant
    public static final byte ERR_ITEMS = 3;    // pas assez d'exemplaires en inventaire
    public static final byte ERR_FULL = 4;     // pas la place d'accueillir la marchandise
    public static final byte ERR_INVALID = 5;  // index / quantité hors bornes (client trafiqué)

    public static final Id<ShopResultPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "shop_result"));

    public static final PacketCodec<RegistryByteBuf, ShopResultPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeVarLong(p.balance); buf.writeByte(p.code); buf.writeVarInt(p.qty); },
            buf -> new ShopResultPayload(buf.readVarLong(), buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
