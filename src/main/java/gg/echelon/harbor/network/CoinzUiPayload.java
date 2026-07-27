package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : ouvre (ou rafraîchit) le PORTEFEUILLE CoinZ — écran {@code /coinz}.
 *
 * <p>Porte le solde du joueur, son rang réel dans le classement complet (même
 * s'il est hors du top envoyé), le classement lui-même, et un retour ponctuel
 * après une tentative d'envoi ({@code feedbackKey} = clé de traduction,
 * {@code feedbackArg} = argument déjà formaté serveur). {@code feedbackKey}
 * vide = pas de message.</p>
 */
public record CoinzUiPayload(long balance, long coinz, int rank, List<Entry> top,
                             String feedbackKey, String feedbackArg, boolean feedbackOk)
        implements CustomPayload {
    // NOTE double monnaie : {@code balance}/{@code rank}/{@code top} portent
    // désormais l'OR (monnaie de jeu, vedette de l'écran) ; {@code coinz} est
    // le solde PREMIUM affiché dans l'encart secondaire.

    /** une ligne de classement. {@code self} = c'est le joueur destinataire. */
    public record Entry(String name, long amount, boolean self) {}

    public static final Id<CoinzUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "coinz_ui"));

    public static final PacketCodec<RegistryByteBuf, CoinzUiPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarLong(p.balance);
                buf.writeVarLong(p.coinz);
                buf.writeVarInt(p.rank);
                buf.writeVarInt(p.top.size());
                for (Entry e : p.top) {
                    buf.writeString(e.name());
                    buf.writeVarLong(e.amount());
                    buf.writeBoolean(e.self());
                }
                buf.writeString(p.feedbackKey);
                buf.writeString(p.feedbackArg);
                buf.writeBoolean(p.feedbackOk);
            },
            buf -> {
                long bal = buf.readVarLong();
                long coinz = buf.readVarLong();
                int rank = buf.readVarInt();
                int n = buf.readVarInt();
                List<Entry> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(new Entry(buf.readString(), buf.readVarLong(), buf.readBoolean()));
                }
                String key = buf.readString();
                String arg = buf.readString();
                boolean ok = buf.readBoolean();
                return new CoinzUiPayload(bal, coinz, rank, list, key, arg, ok);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
