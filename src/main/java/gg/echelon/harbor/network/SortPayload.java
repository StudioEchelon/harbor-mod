package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : trier le conteneur ouvert (0), l'inventaire joueur (1),
 *  ou tout déposer dans le coffre (2 = quick-stack). */
public record SortPayload(byte target) implements CustomPayload {

    public static final byte CONTAINER = 0, PLAYER = 1, QUICK_STACK = 2;

    public static final Id<SortPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "sort"));

    public static final PacketCodec<RegistryByteBuf, SortPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeByte(p.target),
            buf -> new SortPayload(buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
