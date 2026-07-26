package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : état météo du monde océan.
 * type : 0 calme, 1 grain, 2 tempête, 3 brume, 4 mer d'huile.
 * secondsLeft : temps restant de l'événement (0 en calme), pour le HUD.
 */
public record WeatherPayload(byte type, int secondsLeft) implements CustomPayload {

    public static final Id<WeatherPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "weather"));

    public static final PacketCodec<RegistryByteBuf, WeatherPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeByte(p.type);
                buf.writeVarInt(p.secondsLeft);
            },
            buf -> new WeatherPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
