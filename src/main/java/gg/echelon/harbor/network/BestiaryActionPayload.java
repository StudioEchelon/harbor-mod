package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S — action sur le BESTIAIRE (Phase 5).
 * <ul>
 *   <li>0 = rafraîchir ;</li>
 *   <li>1 = réclamer la récompense de complétion de la région {@code a}.</li>
 * </ul>
 */
public record BestiaryActionPayload(byte op, int a) implements CustomPayload {

    public static final Id<BestiaryActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "bestiary_action"));

    public static final PacketCodec<RegistryByteBuf, BestiaryActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.a); },
            buf -> new BestiaryActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
