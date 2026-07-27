package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : ouvre (ou rafraîchit) l'écran des 100 succès — bitset sur 2 long. */
public record AchievementsDataPayload(long bits0, long bits1) implements CustomPayload {

    public static final Id<AchievementsDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "achievements_data"));

    public static final PacketCodec<RegistryByteBuf, AchievementsDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeLong(p.bits0); buf.writeLong(p.bits1); },
            buf -> new AchievementsDataPayload(buf.readLong(), buf.readLong()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
