package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : un RAYON de bâton en zircon vient d'être tiré, du point {@code from} au
 * point {@code to}. Le rayon est un hitscan — il n'existe aucune entité à
 * suivre, donc sans ce paquet le client n'aurait rien à dessiner. {@code el}
 * est l'ordinal du thème ({@code ZirconElement.El}) : il donne sa couleur au
 * trait.
 */
public record ZirconBeamPayload(double x1, double y1, double z1,
                                double x2, double y2, double z2,
                                int el) implements CustomPayload {

    public static final Id<ZirconBeamPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "zircon_beam"));

    public static final PacketCodec<RegistryByteBuf, ZirconBeamPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeDouble(p.x1); buf.writeDouble(p.y1); buf.writeDouble(p.z1);
                buf.writeDouble(p.x2); buf.writeDouble(p.y2); buf.writeDouble(p.z2);
                buf.writeVarInt(p.el);
            },
            buf -> new ZirconBeamPayload(buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
