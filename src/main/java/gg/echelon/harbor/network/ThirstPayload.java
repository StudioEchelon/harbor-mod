package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** S2C : niveau de soif (0-20) pour le HUD gouttes. */
public record ThirstPayload(float thirst) implements CustomPayload {

    public static final Id<ThirstPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "thirst"));

    public static final PacketCodec<RegistryByteBuf, ThirstPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeFloat(p.thirst),
            buf -> new ThirstPayload(buf.readFloat()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
