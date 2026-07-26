package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : le joueur clique « EMBARQUER » vers un warp. Le serveur re-résout la destination. */
public record WarpGoPayload(String name) implements CustomPayload {

    public static final Id<WarpGoPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "warp_go"));

    public static final PacketCodec<RegistryByteBuf, WarpGoPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeString(p.name),
            buf -> new WarpGoPayload(buf.readString()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
