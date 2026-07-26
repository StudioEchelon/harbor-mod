package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C — ÉTAT de l'outil de build poussé au joueur pour alimenter la GUI
 * ({@code client.BuildToolScreen}). Contient le bloc courant, le pinceau et son
 * rayon, le masque, le motif (pattern) et un résumé de la sélection (dimensions
 * + volume). Le drapeau {@code open} demande l'ouverture de l'écran (sinon on ne
 * fait que rafraîchir un écran déjà affiché).
 */
public record BuildUiPayload(boolean open, String block, int brush, int radius,
                             String mask, String pattern,
                             int dx, int dy, int dz, long volume, int undo, int redo)
        implements CustomPayload {

    public static final Id<BuildUiPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "build_ui"));

    public static final PacketCodec<RegistryByteBuf, BuildUiPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBoolean(p.open);
                buf.writeString(p.block, 128);
                buf.writeVarInt(p.brush);
                buf.writeVarInt(p.radius);
                buf.writeString(p.mask, 128);
                buf.writeString(p.pattern, 256);
                buf.writeVarInt(p.dx);
                buf.writeVarInt(p.dy);
                buf.writeVarInt(p.dz);
                buf.writeVarLong(p.volume);
                buf.writeVarInt(p.undo);
                buf.writeVarInt(p.redo);
            },
            buf -> new BuildUiPayload(
                    buf.readBoolean(), buf.readString(128), buf.readVarInt(), buf.readVarInt(),
                    buf.readString(128), buf.readString(256),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarLong(), buf.readVarInt(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
