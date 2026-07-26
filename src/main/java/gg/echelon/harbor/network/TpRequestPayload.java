package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : demande de téléportation à afficher chez le DESTINATAIRE sous forme de
 * panneau SDF (tête + rang + compte à rebours + raccourcis Y/N). Le serveur
 * reste seul maître : le client ne fait qu'afficher et renvoyer /tpaccept ou
 * /tpdeny.
 *
 * <ul>
 *   <li>{@code kind} 0 = /tpa (le demandeur veut venir chez moi),
 *       1 = /tpahere (le demandeur veut que je vienne chez lui).</li>
 *   <li>{@code seconds} = 0 avec {@code clear} true → ranger le panneau
 *       (demande expirée, acceptée ou refusée).</li>
 * </ul>
 */
public record TpRequestPayload(String fromName, String rankIcon, String rankName,
                               int rankColor, int seconds, byte kind, boolean clear)
        implements CustomPayload {

    public static final Id<TpRequestPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "tp_request"));

    public static final PacketCodec<RegistryByteBuf, TpRequestPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.fromName, 16);
                buf.writeString(p.rankIcon, 8);
                buf.writeString(p.rankName, 32);
                buf.writeVarInt(p.rankColor);
                buf.writeVarInt(p.seconds);
                buf.writeByte(p.kind);
                buf.writeBoolean(p.clear);
            },
            buf -> new TpRequestPayload(buf.readString(16), buf.readString(8), buf.readString(32),
                    buf.readVarInt(), buf.readVarInt(), buf.readByte(), buf.readBoolean()));

    /** raccourci pour ranger le panneau. */
    public static TpRequestPayload dismiss() {
        return new TpRequestPayload("", "", "", 0, 0, (byte) 0, true);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
