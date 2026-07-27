package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état complet d'une partie de LOTO (envoyé à l'ouverture de /loto,
 * après un achat de ticket, au lancement du tirage et au « rejouer »).
 *
 * phase : 0 = lobby (achat), 1 = tirage en cours, 2 = terminé.
 * tickets : chaque ticket = 15 numéros (grille 3×5, ligne par ligne).
 * drawn : numéros déjà tirés, dans l'ordre du tirage.
 * tiers : bits des paliers déjà payés (1 = quine, 2 = double quine, 4 = carton).
 * totalWon : CoinZ crédités depuis le début de la partie.
 * maxDraws : nombre max de numéros tirés (60).
 * balance : solde CoinZ courant du joueur (pour griser l'achat).
 */
public record LotoStatePayload(byte phase, int[][] tickets, int[] drawn,
                               byte tiers, int totalWon, int maxDraws,
                               long balance) implements CustomPayload {

    public static final Id<LotoStatePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "loto_state"));

    public static final PacketCodec<RegistryByteBuf, LotoStatePayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.phase);
                buf.writeByte(p.tickets.length);
                for (int[] t : p.tickets) for (int n : t) buf.writeByte(n);
                buf.writeVarInt(p.drawn.length);
                for (int n : p.drawn) buf.writeByte(n);
                buf.writeByte(p.tiers);
                buf.writeVarInt(p.totalWon);
                buf.writeVarInt(p.maxDraws);
                buf.writeVarLong(p.balance);
            },
            buf -> {
                byte phase = buf.readByte();
                int tc = buf.readByte();
                int[][] tickets = new int[tc][15];
                for (int i = 0; i < tc; i++)
                    for (int j = 0; j < 15; j++) tickets[i][j] = buf.readByte() & 0xFF;
                int dc = buf.readVarInt();
                int[] drawn = new int[dc];
                for (int i = 0; i < dc; i++) drawn[i] = buf.readByte() & 0xFF;
                return new LotoStatePayload(phase, tickets, drawn,
                        buf.readByte(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
