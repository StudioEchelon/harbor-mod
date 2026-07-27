package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action sur le LABORATOIRE. {@code op} : 0 = lancer la recherche de la
 * piste {@code track}, 1 = terminer maintenant (payant, premium), 2 = refresh,
 * 3 = acheter le rang suivant de la piste d'ARMEMENT {@code track} (0..3),
 * 4 = choisir la spécialisation {@code track} (0 = harpon/A, 1 = harpon/B,
 * 2 = fusil/A, 3 = fusil/B — définitif). Le serveur revérifie tout (solde,
 * niveau max, une seule recherche active, pistes au max pour la spé).
 */
public record LabActionPayload(byte op, byte track) implements CustomPayload {

    public static final byte OP_START = 0;
    public static final byte OP_FINISH_NOW = 1;
    public static final byte OP_REFRESH = 2;
    public static final byte OP_ARM_BUY = 3;
    public static final byte OP_ARM_SPEC = 4;

    public static final Id<LabActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "lab_action"));

    public static final PacketCodec<RegistryByteBuf, LabActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.track); },
            buf -> new LabActionPayload(buf.readByte(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
