package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action sur les quêtes du jour. {@code op} : 0 = réclamer la quête
 * {@code slot}, 1 = réclamer le bonus de complétion, 2 = rafraîchir.
 * Le serveur revérifie TOUT (journée en cours, progression atteinte, pas
 * déjà réclamé) — le client ne décide de rien.
 */
public record QuestsActionPayload(byte op, byte slot) implements CustomPayload {

    public static final byte OP_CLAIM = 0;
    public static final byte OP_CLAIM_BONUS = 1;
    public static final byte OP_REFRESH = 2;

    public static final Id<QuestsActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "quests_action"));

    public static final PacketCodec<RegistryByteBuf, QuestsActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.slot); },
            buf -> new QuestsActionPayload(buf.readByte(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
