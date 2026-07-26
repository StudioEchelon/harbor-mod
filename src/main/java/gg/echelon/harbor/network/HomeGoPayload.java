package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : le joueur clique « RENTRER » vers un domicile. Le serveur re-résout la destination. */
public record HomeGoPayload(String name) implements CustomPayload {

    public static final Id<HomeGoPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "home_go"));

    public static final PacketCodec<RegistryByteBuf, HomeGoPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeString(p.name),
            buf -> new HomeGoPayload(buf.readString()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
