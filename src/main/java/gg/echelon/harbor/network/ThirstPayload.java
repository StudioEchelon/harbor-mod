package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état de soif du joueur pour le HUD.
 * <ul>
 *   <li>{@code thirst} 0-20 → les 10 gouttes ;</li>
 *   <li>{@code salt} 0-20 → teinte les gouttes en vert saumâtre et allume le
 *       repère « sel » : le joueur voit d'un coup d'œil POURQUOI sa jauge
 *       tombe trop vite après avoir bu de l'eau de mer.</li>
 * </ul>
 */
public record ThirstPayload(float thirst, float salt) implements CustomPayload {

    public static final Id<ThirstPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "thirst"));

    public static final PacketCodec<RegistryByteBuf, ThirstPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeFloat(p.thirst); buf.writeFloat(p.salt); },
            buf -> new ThirstPayload(buf.readFloat(), buf.readFloat()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
