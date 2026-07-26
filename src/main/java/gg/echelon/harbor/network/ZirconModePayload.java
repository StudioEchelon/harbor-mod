package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : cycle le mode de l'armure en Zircon (touche Z). */
public record ZirconModePayload() implements CustomPayload {

    public static final Id<ZirconModePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "zircon_mode"));
    public static final ZirconModePayload INSTANCE = new ZirconModePayload();

    public static final PacketCodec<RegistryByteBuf, ZirconModePayload> CODEC =
            PacketCodec.unit(INSTANCE);

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
