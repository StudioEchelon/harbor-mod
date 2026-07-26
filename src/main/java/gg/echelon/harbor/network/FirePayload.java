package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : le joueur tire avec l'arme pirate en main (clic droit maintenu).
 *  ads = visée épaulée côté client → le serveur resserre le cône de spread. */
public record FirePayload(boolean ads) implements CustomPayload {

    public static final Id<FirePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "fire"));
    public static final PacketCodec<RegistryByteBuf, FirePayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeBoolean(p.ads),
            buf -> new FirePayload(buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
