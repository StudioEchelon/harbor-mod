package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * S2C : la LIGNE DE QUÊTES du port (arbre principale/secondaires — pilier 2).
 * {@code open} = true → ouvre l'écran ; false = rafraîchissement sur place.
 *
 * <p>{@code parent} : index de la quête PRINCIPALE à laquelle une secondaire
 * est visuellement rattachée dans l'arbre (-1 = nœud de la chaîne principale).
 * L'arbre est donc entièrement décrit par le serveur — le client ne connaît
 * aucune quête en dur.</p>
 */
public record QuestLinePayload(List<Row> rows, long claimedMask, boolean open)
        implements CustomPayload {

    /** un nœud de l'arbre : libellés, progression, récompense, rattachement. */
    public record Row(String icon, String name, String desc, long progress, int goal,
                      int gold, int xp, int keys, boolean main, int parent, int border) {}

    public static final Id<QuestLinePayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "quest_line"));

    public static final PacketCodec<RegistryByteBuf, QuestLinePayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.rows.size());
                for (Row r : p.rows) {
                    buf.writeString(r.icon(), 64);
                    buf.writeString(r.name(), 64);
                    buf.writeString(r.desc(), 200);
                    buf.writeVarLong(r.progress());
                    buf.writeVarInt(r.goal());
                    buf.writeVarInt(r.gold());
                    buf.writeVarInt(r.xp());
                    buf.writeVarInt(r.keys());
                    buf.writeBoolean(r.main());
                    buf.writeVarInt(r.parent() + 2);   // -2 tertiaire → 0, -1 principale → 1
                    buf.writeVarInt(r.border());
                }
                buf.writeVarLong(p.claimedMask);
                buf.writeBoolean(p.open);
            },
            buf -> {
                int n = buf.readVarInt();
                List<Row> rows = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    rows.add(new Row(buf.readString(64), buf.readString(64), buf.readString(200),
                            buf.readVarLong(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                            buf.readVarInt(), buf.readBoolean(), buf.readVarInt() - 2, buf.readVarInt()));
                }
                return new QuestLinePayload(rows, buf.readVarLong(), buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
