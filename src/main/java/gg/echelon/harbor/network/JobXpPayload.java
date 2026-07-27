package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — gain d'XP de métier (micro-barre près de la hotbar).
 * {@code job} = Job.ordinal(), {@code amount} = XP gagnée par l'action,
 * {@code xpIn}/{@code xpNeed} = progression dans le niveau APRÈS le gain,
 * {@code level} = niveau courant après le gain.
 */
public record JobXpPayload(int job, int amount, long xpIn, long xpNeed, int level)
        implements CustomPayload {

    public static final Id<JobXpPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "job_xp"));

    public static final PacketCodec<RegistryByteBuf, JobXpPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.job);
                buf.writeVarInt(p.amount);
                buf.writeVarLong(p.xpIn);
                buf.writeVarLong(p.xpNeed);
                buf.writeVarInt(p.level);
            },
            buf -> new JobXpPayload(buf.readVarInt(), buf.readVarInt(),
                    buf.readVarLong(), buf.readVarLong(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
