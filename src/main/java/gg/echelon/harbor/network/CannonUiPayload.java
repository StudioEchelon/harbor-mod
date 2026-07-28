package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * S2C : état d'un CANON. {@code mode} pilote ce que le client en fait :
 * <ul>
 *   <li>{@link #MODE_STATE} : simple rafraîchissement (l'écran ne se met à jour
 *       que s'il est déjà ouvert) ;</li>
 *   <li>{@link #MODE_OPEN} : ouvre l'écran de soute ;</li>
 *   <li>{@link #MODE_MAN_ON} / {@link #MODE_MAN_OFF} : entrée / sortie du POSTE
 *       DE TIR (le client active alors la visée souris + l'aperçu de parabole).</li>
 * </ul>
 * {@code reload} est un nombre de TICKS restants (figé en instant côté client à
 * la réception) et {@code range} la portée estimée en blocs pour la visée
 * courante — les deux sont calculés serveur, jamais devinés par l'écran.
 */
public record CannonUiPayload(byte mode, BlockPos pos, int[] ammo, int selected, int powder,
                              float yaw, float pitch, int reload, int range)
        implements CustomPayload {

    public static final byte MODE_STATE = 0;
    public static final byte MODE_OPEN = 1;
    public static final byte MODE_MAN_ON = 2;
    public static final byte MODE_MAN_OFF = 3;

    public static final Id<CannonUiPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "cannon_ui"));

    public static final PacketCodec<RegistryByteBuf, CannonUiPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.mode);
                buf.writeBlockPos(p.pos);
                buf.writeVarInt(p.ammo.length);
                for (int v : p.ammo) buf.writeVarInt(v);
                buf.writeVarInt(p.selected);
                buf.writeVarInt(p.powder);
                buf.writeFloat(p.yaw);
                buf.writeFloat(p.pitch);
                buf.writeVarInt(p.reload);
                buf.writeVarInt(p.range);
            },
            buf -> {
                byte mode = buf.readByte();
                BlockPos pos = buf.readBlockPos();
                int n = buf.readVarInt();
                int[] ammo = new int[n];
                for (int i = 0; i < n; i++) ammo[i] = buf.readVarInt();
                return new CannonUiPayload(mode, pos, ammo, buf.readVarInt(), buf.readVarInt(),
                        buf.readFloat(), buf.readFloat(), buf.readVarInt(), buf.readVarInt());
            });

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
