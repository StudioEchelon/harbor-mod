package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : toast dédié « objectif accompli » (Journal de bord) — nom + récompense,
 *  item représentatif choisi côté client (clé de caisse si {@code keys>0}, sinon émeraude). */
public record QuestToastPayload(String name, int keys, int emeralds) implements CustomPayload {

    public static final Id<QuestToastPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "quest_toast"));

    public static final PacketCodec<RegistryByteBuf, QuestToastPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.name, 64);
                buf.writeVarInt(p.keys);
                buf.writeVarInt(p.emeralds);
            },
            buf -> new QuestToastPayload(buf.readString(64), buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
