package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : action marché — 0 acheter boutique(idx) · 1 vendre main · 2 acheter annonce(id) · 3 publier main(prix) · 4 réclamer crédits. */
public record MarketActionPayload(byte op, int a) implements CustomPayload {

    public static final Id<MarketActionPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "market_action"));

    public static final PacketCodec<RegistryByteBuf, MarketActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.a); },
            buf -> new MarketActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
