package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — état complet des 5 métiers du joueur, ouvre (ou rafraîchit) l'écran
 * {@code /metiers}. Tableaux indexés par {@code Job.ordinal()} :
 * niveau, XP dans le niveau courant, XP requise pour le niveau suivant
 * (0 si niveau max), XP totale accumulée (vie du compte).
 */
public record JobsDataPayload(int[] level, long[] xpIn, long[] xpNeed, long[] total, boolean open)
        implements CustomPayload {

    public static final Id<JobsDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "jobs_data"));

    public static final PacketCodec<RegistryByteBuf, JobsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.level.length);
                for (int i = 0; i < p.level.length; i++) {
                    buf.writeVarInt(p.level[i]);
                    buf.writeVarLong(p.xpIn[i]);
                    buf.writeVarLong(p.xpNeed[i]);
                    buf.writeVarLong(p.total[i]);
                }
                buf.writeBoolean(p.open);
            },
            buf -> {
                int n = buf.readVarInt();
                int[] lv = new int[n];
                long[] in = new long[n], need = new long[n], tot = new long[n];
                for (int i = 0; i < n; i++) {
                    lv[i] = buf.readVarInt();
                    in[i] = buf.readVarLong();
                    need[i] = buf.readVarLong();
                    tot[i] = buf.readVarLong();
                }
                return new JobsDataPayload(lv, in, need, tot, buf.readBoolean());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
