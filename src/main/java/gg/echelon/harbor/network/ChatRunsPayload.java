package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : intervalles colorés du message qui va suivre, encodés "start:end:rgb;…".
 * Envoyé JUSTE AVANT le paquet de chat (même connexion ⇒ ordre garanti) ; le
 * serveur le consomme pour le prochain message de ce joueur.
 * <p>On ne peut PAS encoder les couleurs dans le texte : le § est refusé par la
 * validation vanilla du chat (kick "Illegal characters in chat").
 */
public record ChatRunsPayload(String runs) implements CustomPayload {

    public static final Id<ChatRunsPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "chat_runs"));

    public static final PacketCodec<RegistryByteBuf, ChatRunsPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeString(p.runs, 1024),
            buf -> new ChatRunsPayload(buf.readString(1024)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
