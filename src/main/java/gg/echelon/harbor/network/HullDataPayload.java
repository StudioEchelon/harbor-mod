package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état des PALIERS DE COQUE (Phase 3) pour l'écran {@code /coque}.
 * Les stats par palier sont SCELLÉES SERVEUR et voyagent ici (le client ne
 * lit aucune table privée) : l'écran est purement présentateur, l'autorité
 * (coût CoinZ + gate réputation) reste au serveur via {@link HullActionPayload}.
 *
 * @param open       ouvre l'écran (sinon rafraîchissement sur place)
 * @param level      palier actuel (1..maxLevel)
 * @param maxLevel   palier maximum
 * @param balance    solde CoinZ (affordabilité)
 * @param bestTier   meilleur palier de réputation du joueur (gate)
 * @param sailPct    vitesse de voile par palier, en % (len = maxLevel)
 * @param cargoCap   capacité de cale par palier (len = maxLevel)
 * @param sonar      portée sonar par palier, en blocs (len = maxLevel)
 * @param cannon     socles de canon par palier (len = maxLevel)
 * @param upgradeCost coût CoinZ pour passer du palier (i+1) au (i+2) ; 0 au max (len = maxLevel)
 * @param reqTier    palier de réputation requis pour ATTEINDRE le palier (i+1) (len = maxLevel)
 */
public record HullDataPayload(boolean open, int level, int maxLevel, long balance, int bestTier,
                              int[] sailPct, int[] cargoCap, int[] sonar, int[] cannon,
                              int[] upgradeCost, int[] reqTier) implements CustomPayload {

    public static final Id<HullDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "hull_data"));

    private static void writeArr(RegistryByteBuf buf, int[] a, int n) {
        for (int i = 0; i < n; i++) buf.writeVarInt(i < a.length ? a[i] : 0);
    }

    private static int[] readArr(RegistryByteBuf buf, int n) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = buf.readVarInt();
        return a;
    }

    public static final PacketCodec<RegistryByteBuf, HullDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeVarInt(p.level);
                buf.writeVarInt(p.maxLevel);
                buf.writeVarLong(p.balance);
                buf.writeVarInt(p.bestTier);
                writeArr(buf, p.sailPct, p.maxLevel);
                writeArr(buf, p.cargoCap, p.maxLevel);
                writeArr(buf, p.sonar, p.maxLevel);
                writeArr(buf, p.cannon, p.maxLevel);
                writeArr(buf, p.upgradeCost, p.maxLevel);
                writeArr(buf, p.reqTier, p.maxLevel);
            },
            buf -> {
                boolean open = buf.readBoolean();
                int level = buf.readVarInt();
                int maxLevel = buf.readVarInt();
                long balance = buf.readVarLong();
                int bestTier = buf.readVarInt();
                int[] sailPct = readArr(buf, maxLevel);
                int[] cargoCap = readArr(buf, maxLevel);
                int[] sonar = readArr(buf, maxLevel);
                int[] cannon = readArr(buf, maxLevel);
                int[] upgradeCost = readArr(buf, maxLevel);
                int[] reqTier = readArr(buf, maxLevel);
                return new HullDataPayload(open, level, maxLevel, balance, bestTier,
                        sailPct, cargoCap, sonar, cannon, upgradeCost, reqTier);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
