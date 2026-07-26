package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action du panneau /staff. TOUT est revérifié côté serveur (permission +
 * hiérarchie de grade) — le client n'est JAMAIS cru sur parole.
 * <p>op — 0 refresh/open · 1 mute · 2 unmute · 3 kick · 4 ban · 5 unban ·
 * 6 freeze (bascule) · 7 warn · 8 clearchat global · 9 clearchat d'un joueur ·
 * 10 signalement traité (id) · 11 se téléporter à la cible (spectate).
 * <p>{@code target} = pseudo · {@code dur} = durée ("10m","2h","7d","perm") ·
 * {@code reason} = raison · {@code id} = identifiant de signalement (op 10).
 */
public record StaffActionPayload(byte op, String target, String dur, String reason, int id)
        implements CustomPayload {

    public static final Id<StaffActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "staff_action"));

    public static final PacketCodec<RegistryByteBuf, StaffActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.op);
                buf.writeString(p.target, 24);
                buf.writeString(p.dur, 12);
                buf.writeString(p.reason, 200);
                buf.writeVarInt(p.id);
            },
            buf -> new StaffActionPayload(buf.readByte(), buf.readString(24), buf.readString(12),
                    buf.readString(200), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
