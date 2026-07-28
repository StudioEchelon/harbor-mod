package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : les quêtes du jour. {@code open} = true → ouvre l'écran ; false =
 * simple rafraîchissement (l'écran ne bouge que s'il est déjà affiché).
 *
 * <p>{@code claimedMask} : bit i = quête i déjà réclamée. {@code bonusReady} :
 * les 5 quêtes sont finies ET réclamées → le bonus de complétion est
 * disponible. {@code resetInMs} est une DURÉE (figée en instant côté client à
 * la réception, comme {@link LabDataPayload}) : jamais d'horloge absolue sur
 * le fil, les fuseaux des joueurs ne sont pas ceux du serveur.</p>
 */
public record QuestsDataPayload(List<Row> rows, int claimedMask, boolean bonusClaimed,
                                boolean bonusReady, long resetInMs,
                                int bonusGold, int bonusXp, int bonusKeys,
                                long balance, int perfectDays, boolean open)
        implements CustomPayload {

    /** une ligne de l'écran : libellés, progression et récompense. */
    public record Row(String icon, String name, String desc, long progress, int goal,
                      int gold, int xp, int keys, String item, int itemCount) {}

    public static final Id<QuestsDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "quests_data"));

    public static final PacketCodec<RegistryByteBuf, QuestsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.rows.size());
                for (Row r : p.rows) {
                    buf.writeString(r.icon(), 8);
                    buf.writeString(r.name(), 64);
                    buf.writeString(r.desc(), 160);
                    buf.writeVarLong(r.progress());
                    buf.writeVarInt(r.goal());
                    buf.writeVarInt(r.gold());
                    buf.writeVarInt(r.xp());
                    buf.writeVarInt(r.keys());
                    buf.writeString(r.item(), 128);
                    buf.writeVarInt(r.itemCount());
                }
                buf.writeVarInt(p.claimedMask);
                buf.writeBoolean(p.bonusClaimed);
                buf.writeBoolean(p.bonusReady);
                buf.writeVarLong(p.resetInMs);
                buf.writeVarInt(p.bonusGold);
                buf.writeVarInt(p.bonusXp);
                buf.writeVarInt(p.bonusKeys);
                buf.writeVarLong(p.balance);
                buf.writeVarInt(p.perfectDays);
                buf.writeBoolean(p.open);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Row> rows = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    rows.add(new Row(buf.readString(8), buf.readString(64), buf.readString(160),
                            buf.readVarLong(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readString(128), buf.readVarInt()));
                }
                return new QuestsDataPayload(rows, buf.readVarInt(), buf.readBoolean(),
                        buf.readBoolean(), buf.readVarLong(), buf.readVarInt(), buf.readVarInt(),
                        buf.readVarInt(), buf.readVarLong(), buf.readVarInt(), buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
