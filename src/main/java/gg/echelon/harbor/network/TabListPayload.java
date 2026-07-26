package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * S2C : métadonnées Harbor de la LISTE DES JOUEURS (touche Tab).
 * Le vanilla ne transporte ni le rang ni le clan — on les envoie ici, une
 * fois au join puis UNIQUEMENT quand la composition change (signature) ou
 * toutes les 5 s pour rafraîchir le TPS. Jamais par tick.
 *
 * tps10 : TPS × 10 (0-200), mesuré côté serveur en moyenne glissante.
 */
public record TabListPayload(byte tps10, List<Entry> entries) implements CustomPayload {

    /** rang (index dans Ranks.RANKS) + tag de clan ("" si sans clan). */
    public record Entry(UUID id, byte rank, String clan) {}

    public static final Id<TabListPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "tab_list"));

    public static final PacketCodec<RegistryByteBuf, TabListPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.tps10);
                buf.writeVarInt(p.entries.size());
                for (Entry e : p.entries) {
                    buf.writeUuid(e.id());
                    buf.writeByte(e.rank());
                    buf.writeString(e.clan(), 8);
                }
            },
            buf -> {
                byte tps = buf.readByte();
                int n = buf.readVarInt();
                List<Entry> out = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    out.add(new Entry(buf.readUuid(), buf.readByte(), buf.readString(8)));
                }
                return new TabListPayload(tps, out);
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
