package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : le joueur a-t-il le droit de colorer son chat (OP 2+ ou 3 derniers rangs). */
public record ChatPermPayload(boolean colors) implements CustomPayload {

    public static final Id<ChatPermPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "chat_perm"));

    public static final PacketCodec<RegistryByteBuf, ChatPermPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeBoolean(p.colors),
            buf -> new ChatPermPayload(buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
