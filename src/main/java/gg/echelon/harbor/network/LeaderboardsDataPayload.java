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
 * fixe [richesse, prestige, echelonium, donjons, réputation] ; leurs titres sont
 * connus côté client (clés {@code harbor.board.*}). Chaque ligne porte un nom et
 * une valeur DÉJÀ FORMATÉE serveur (avec le suffixe/symbole).
 */
public record LeaderboardsDataPayload(List<Board> boards) implements CustomPayload {

    public record Row(String name, String value) {}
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
                    }
                }
            },
            buf -> {
                int nb = buf.readVarInt();
                List<Board> boards = new ArrayList<>(nb);
                for (int i = 0; i < nb; i++) {
                    int nr = buf.readVarInt();
                    List<Row> rows = new ArrayList<>(nr);
                    for (int j = 0; j < nr; j++) rows.add(new Row(buf.readString(), buf.readString()));
                    boards.add(new Board(rows));
                }
                return new LeaderboardsDataPayload(boards);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
