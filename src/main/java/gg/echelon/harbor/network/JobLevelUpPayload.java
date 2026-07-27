package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — passage de niveau d'un métier (toast spectaculaire côté client).
 * {@code job} = Job.ordinal(), {@code level} = nouveau niveau,
 * {@code unlock} = ligne « ce que ça débloque » déjà formatée serveur
 * (récompense du palier ou progression du bonus passif),
 * {@code epic} = vrai aux grands paliers (10/25/50) → version majorée.
 */
public record JobLevelUpPayload(int job, int level, String unlock, boolean epic)
        implements CustomPayload {

    public static final Id<JobLevelUpPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "job_level_up"));

    public static final PacketCodec<RegistryByteBuf, JobLevelUpPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeVarInt(p.job);
                buf.writeVarInt(p.level);
                buf.writeString(p.unlock, 96);
                buf.writeBoolean(p.epic);
            },
            buf -> new JobLevelUpPayload(buf.readVarInt(), buf.readVarInt(),
                    buf.readString(96), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
