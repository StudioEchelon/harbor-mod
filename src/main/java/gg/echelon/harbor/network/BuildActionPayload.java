package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — ACTION de la GUI de build. {@code op} = code d'opération, {@code arg} =
 * chaîne facultative (id de bloc, pattern…), {@code num} = entier facultatif
 * (rayon, type de pinceau…). Le serveur re-vérifie TOUJOURS la permission et
 * borne le volume avant d'exécuter (voir {@code game.BuildTool}).
 */
public record BuildActionPayload(byte op, String arg, int num) implements CustomPayload {

    public static final Id<BuildActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "build_action"));

    public static final PacketCodec<RegistryByteBuf, BuildActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.op);
                buf.writeString(p.arg == null ? "" : p.arg, 256);
                buf.writeVarInt(p.num);
            },
            buf -> new BuildActionPayload(buf.readByte(), buf.readString(256), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
