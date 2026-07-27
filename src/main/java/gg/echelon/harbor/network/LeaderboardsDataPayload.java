package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C — CLASSEMENTS agrégés (Phase 5) pour l'écran {@code /classements}. Écran
 * en LECTURE SEULE : aucune action client. Les tableaux arrivent dans l'ordre
 * fixe [progression, richesse, prestige, echelonium, donjons, réputation] ;
 * leurs titres sont connus côté client (clés {@code harbor.board.*}). Chaque
 * ligne porte un nom, une valeur DÉJÀ FORMATÉE serveur (suffixe/symbole) et un
 * {@code detail} (décomposition du score, tooltip) — vide hors progression.
 *
 * <p>Épinglage « TOI » (progression) : {@code myRank} (0 = pas classé),
 * {@code myValue} (score formaté) et {@code myDetail} permettent au client
 * d'afficher son rang même hors du top visible, et de surligner sa ligne si
 * elle est dans le top.</p>
 */
public record LeaderboardsDataPayload(List<Board> boards, int myRank, String myValue,
                                      String myDetail) implements CustomPayload {

    public record Row(String name, String value, String detail) {}
    public record Board(List<Row> rows) {}

    public static final Id<LeaderboardsDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "leaderboards_data"));

    public static final PacketCodec<RegistryByteBuf, LeaderboardsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.boards.size());
                for (Board b : p.boards) {
                    buf.writeVarInt(b.rows().size());
                    for (Row r : b.rows()) {
                        buf.writeString(r.name());
                        buf.writeString(r.value());
                        buf.writeString(r.detail());
                    }
                }
                buf.writeVarInt(p.myRank);
                buf.writeString(p.myValue);
                buf.writeString(p.myDetail);
            },
            buf -> {
                int nb = buf.readVarInt();
                List<Board> boards = new ArrayList<>(nb);
                for (int i = 0; i < nb; i++) {
                    int nr = buf.readVarInt();
                    List<Row> rows = new ArrayList<>(nr);
                    for (int j = 0; j < nr; j++)
                        rows.add(new Row(buf.readString(), buf.readString(), buf.readString()));
                    boards.add(new Board(rows));
                }
                return new LeaderboardsDataPayload(boards, buf.readVarInt(), buf.readString(), buf.readString());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
