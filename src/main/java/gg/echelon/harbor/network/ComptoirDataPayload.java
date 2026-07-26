package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état du COMPTOIR (Phase 3) : onglet CARGO (dépôt du butin porté) +
 * onglet FACTIONS (fusion de {@code /reputation}). Tout est scellé serveur :
 * la valeur du cargo et les points de réputation sont calculés côté serveur,
 * le client n'affiche que ce qu'on lui envoie.
 *
 * @param open         ouvre l'écran (sinon rafraîchissement sur place)
 * @param tab          onglet initial à l'ouverture (0 = cargo, 1 = factions)
 * @param balance      solde CoinZ
 * @param nearTerminal un terminal HarborOS est-il à portée (gate du dépôt) ?
 * @param cargoCount   nombre de cargos lourds portés
 * @param cargoPayout  paiement CoinZ estimé si on dépose maintenant
 * @param repPoints    points de réputation par faction (len = count)
 * @param repTier      palier atteint par faction (len = count)
 * @param repCurMin    seuil de points du palier courant (len = count)
 * @param repNextMin   seuil du palier suivant, -1 si palier max (len = count)
 */
public record ComptoirDataPayload(boolean open, byte tab, long balance, boolean nearTerminal,
                                  int cargoCount, long cargoPayout,
                                  int[] repPoints, int[] repTier, int[] repCurMin, int[] repNextMin)
        implements CustomPayload {

    public static final Id<ComptoirDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "comptoir_data"));

    private static void writeArr(RegistryByteBuf buf, int[] a) {
        buf.writeVarInt(a.length);
        for (int v : a) buf.writeVarInt(v);
    }

    private static int[] readArr(RegistryByteBuf buf) {
        int[] a = new int[buf.readVarInt()];
        for (int i = 0; i < a.length; i++) a[i] = buf.readVarInt();
        return a;
    }

    public static final PacketCodec<RegistryByteBuf, ComptoirDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeByte(p.tab);
                buf.writeVarLong(p.balance);
                buf.writeBoolean(p.nearTerminal);
                buf.writeVarInt(p.cargoCount);
                buf.writeVarLong(p.cargoPayout);
                writeArr(buf, p.repPoints);
                writeArr(buf, p.repTier);
                writeArr(buf, p.repCurMin);
                writeArr(buf, p.repNextMin);
            },
            buf -> {
                boolean open = buf.readBoolean();
                byte tab = buf.readByte();
                long balance = buf.readVarLong();
                boolean near = buf.readBoolean();
                int cargoCount = buf.readVarInt();
                long payout = buf.readVarLong();
                int[] pts = readArr(buf);
                int[] tier = readArr(buf);
                int[] curMin = readArr(buf);
                int[] nextMin = readArr(buf);
                return new ComptoirDataPayload(open, tab, balance, near, cargoCount, payout,
                        pts, tier, curMin, nextMin);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
