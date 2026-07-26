package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action de l'écran /battlepass. TOUT est revérifié côté serveur — le
 * client ne décide jamais d'un achat ni d'un déblocage.
 * op — 0 refresh · 1 acheter rangée OR · 2 acheter rangée DIAMANT · 3 réclamer palier.
 * Pour op 3 : {@code row} (0 gratuite, 1 or, 2 diamant) et {@code tier} (palier).
 */
public record BattlePassActionPayload(byte op, byte row, byte tier) implements CustomPayload {

    public static final Id<BattlePassActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "battlepass_action"));

    public static final PacketCodec<RegistryByteBuf, BattlePassActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeByte(p.row); buf.writeByte(p.tier); },
            buf -> new BattlePassActionPayload(buf.readByte(), buf.readByte(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
