package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : VISÉE LIBRE du canon — le client pousse le cap et l'élévation lus sur
 * sa souris pendant qu'il tient le poste de tir (2 fois par tick au plus, et
 * seulement si la visée a bougé). Le serveur BORNE l'élévation au berceau de la
 * pièce et vérifie que le joueur est bien à son poste : ce paquet ne permet
 * donc rien qu'un joueur légitime ne puisse faire à la main.
 */
public record CannonAimPayload(float yaw, float pitch) implements CustomPayload {

    public static final Id<CannonAimPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "cannon_aim"));

    public static final PacketCodec<RegistryByteBuf, CannonAimPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeFloat(p.yaw); buf.writeFloat(p.pitch); },
            buf -> new CannonAimPayload(buf.readFloat(), buf.readFloat()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
