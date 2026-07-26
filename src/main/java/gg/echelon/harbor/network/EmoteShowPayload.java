package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.UUID;

/** S2C : affiche l'emote d'un joueur proche au-dessus de sa tête. */
public record EmoteShowPayload(UUID player, byte id) implements CustomPayload {

    public static final Id<EmoteShowPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "emote_show"));

    public static final PacketCodec<RegistryByteBuf, EmoteShowPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeUuid(p.player); buf.writeByte(p.id); },
            buf -> new EmoteShowPayload(buf.readUuid(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
