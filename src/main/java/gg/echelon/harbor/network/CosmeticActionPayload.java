package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : action cosmétique — op 0 acheter · 1 équiper · 2 déséquiper (sur l'id). */
public record CosmeticActionPayload(byte op, String id) implements CustomPayload {

    public static final Id<CosmeticActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "cosmetic_action"));

    public static final PacketCodec<RegistryByteBuf, CosmeticActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeString(p.id == null ? "" : p.id); },
            buf -> new CosmeticActionPayload(buf.readByte(), buf.readString()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
