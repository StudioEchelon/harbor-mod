package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : toast dédié « succès débloqué » — nom + récompense, item représentatif
 *  choisi côté client (clé de caisse si {@code keys>0}, sinon émeraude). */
public record AchievementToastPayload(String name, int keys, int emeralds) implements CustomPayload {

    public static final Id<AchievementToastPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "achievement_toast"));

    public static final PacketCodec<RegistryByteBuf, AchievementToastPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.name, 64);
                buf.writeVarInt(p.keys);
                buf.writeVarInt(p.emeralds);
            },
            buf -> new AchievementToastPayload(buf.readString(64), buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
