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
 * S2C : ÉTAT COMPLET de l'écran /battlepass. Envoyé à l'ouverture et à chaque
 * changement (achat/réclamation), jamais par tick. L'état de chaque cellule
 * ({@link Cell#state()}) est calculé côté SERVEUR (autorité) — le client se
 * contente de dessiner.
 * <p>{@code open} = le serveur demande l'ouverture de l'écran (commande).
 */
public record BattlePassUiPayload(boolean open, long xp, int tier, int xpPerTier, int tierCount,
                                  boolean ownedGold, boolean ownedDiamond, long coinz,
                                  int goldPrice, int diamondPrice, int secondsLeft, int season,
                                  List<Cell> cells) implements CustomPayload {

    /** une récompense d'un palier. row : 0 gratuite, 1 or, 2 diamant.
     *  state : 0 verrouillé (palier pas atteint) · 1 réclamable · 2 réclamé ·
     *  3 atteint mais rangée non possédée (à acheter). */
    public record Cell(byte row, byte tier, ItemStack icon, String label, byte state) {}

    public static final Id<BattlePassUiPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "battlepass_ui"));

    public static final PacketCodec<RegistryByteBuf, BattlePassUiPayload> CODEC = PacketCodec.of(
            BattlePassUiPayload::write, BattlePassUiPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(open);
        buf.writeVarLong(xp);
        buf.writeVarInt(tier);
        buf.writeVarInt(xpPerTier);
        buf.writeVarInt(tierCount);
        buf.writeBoolean(ownedGold);
        buf.writeBoolean(ownedDiamond);
        buf.writeVarLong(coinz);
        buf.writeVarInt(goldPrice);
        buf.writeVarInt(diamondPrice);
        buf.writeVarInt(secondsLeft);
        buf.writeVarInt(season);
        buf.writeVarInt(cells.size());
        for (Cell c : cells) {
            buf.writeByte(c.row());
            buf.writeByte(c.tier());
            ItemStack.OPTIONAL_PACKET_CODEC.encode(buf, c.icon());
            buf.writeString(c.label(), 48);
            buf.writeByte(c.state());
        }
    }

    private static BattlePassUiPayload read(RegistryByteBuf buf) {
        boolean open = buf.readBoolean();
        long xp = buf.readVarLong();
        int tier = buf.readVarInt(), xpPerTier = buf.readVarInt(), tierCount = buf.readVarInt();
        boolean og = buf.readBoolean(), od = buf.readBoolean();
        long coinz = buf.readVarLong();
        int gp = buf.readVarInt(), dp = buf.readVarInt(), left = buf.readVarInt(), season = buf.readVarInt();
        int n = buf.readVarInt();
        List<Cell> cells = new ArrayList<>(Math.max(0, n));
        for (int i = 0; i < n; i++) {
            cells.add(new Cell(buf.readByte(), buf.readByte(),
                    ItemStack.OPTIONAL_PACKET_CODEC.decode(buf), buf.readString(48), buf.readByte()));
        }
        return new BattlePassUiPayload(open, xp, tier, xpPerTier, tierCount, og, od, coinz,
                gp, dp, left, season, cells);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
