package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * PORTEFEUILLE : les deux monnaies du joueur et son rang dans chaque
 * classement. Envoyé uniquement en réponse à {@code /money}.
 *
 * @param goldRank  place au classement Or, 0 si non classé
 * @param coinzRank place au classement CoinZ, 0 si non classé
 * @param players   nombre de joueurs classés (pour afficher « 12e sur 340 »)
 */
public record WalletPayload(long gold, long coinz, int goldRank, int coinzRank,
                            int players) implements CustomPayload {

    public static final CustomPayload.Id<WalletPayload> ID =
            new CustomPayload.Id<>(Identifier.of(Harbor.MOD_ID, "wallet"));

    public static final PacketCodec<RegistryByteBuf, WalletPayload> CODEC =
            PacketCodec.of((v, buf) -> {
                buf.writeLong(v.gold());
                buf.writeLong(v.coinz());
                buf.writeVarInt(v.goldRank());
                buf.writeVarInt(v.coinzRank());
                buf.writeVarInt(v.players());
            }, buf -> new WalletPayload(buf.readLong(), buf.readLong(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
