package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : actions de l'écran de la ligne de quêtes.
 * {@code OP_CLAIM} réclame la quête {@code index} ; {@code OP_REFRESH} demande
 * un rafraîchissement (l'écran ouvert le demande périodiquement — le serveur
 * ne garde aucune liste « qui a l'écran ouvert »).
 */
public record QuestLineActionPayload(byte op, byte index) implements CustomPayload {

    public static final byte OP_CLAIM = 0, OP_REFRESH = 1;

    public static final Id<QuestLineActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "quest_line_action"));

    public static final PacketCodec<RegistryByteBuf, QuestLineActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.index); },
            buf -> new QuestLineActionPayload(buf.readByte(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
