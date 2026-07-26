package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état d'un ÉVÉNEMENT OCÉAN pour le HUD bannière.
 * eventId : 0 pluie de débris, 1 frénésie, 2 vague scélérate, 3 marchand fantôme.
 * phase   : 0 début/alerte, 1 en cours, 2 fin.
 * extra   : durée totale en secondes (pour la barre de progression).
 */
public record OceanEventPayload(byte eventId, byte phase, int secondsLeft, int extra)
        implements CustomPayload {

    public static final Id<OceanEventPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "ocean_event"));

    public static final PacketCodec<RegistryByteBuf, OceanEventPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.eventId);
                buf.writeByte(p.phase);
                buf.writeVarInt(p.secondsLeft);
                buf.writeVarInt(p.extra);
            },
            buf -> new OceanEventPayload(buf.readByte(), buf.readByte(),
                    buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
