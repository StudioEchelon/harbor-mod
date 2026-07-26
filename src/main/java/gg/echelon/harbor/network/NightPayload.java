package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état de la nuit en cours (décidé côté serveur, une seule vérité).
 * grade  : 0 nuit claire (pleine lune), 1 nuit normale, 2 nuit noire, 3 nuit d'encre.
 * active : true entre le crépuscule et l'aube (le client fait le fondu lui-même).
 * Envoyé au tirage (tombée de nuit), à l'aube, et à la connexion — jamais par tick.
 */
public record NightPayload(byte grade, boolean active) implements CustomPayload {

    public static final Id<NightPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "night"));

    public static final PacketCodec<RegistryByteBuf, NightPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.grade);
                buf.writeBoolean(p.active);
            },
            buf -> new NightPayload(buf.readByte(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
