package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** C2S : recharge de l'arme pirate en main (clic gauche). */
public record ReloadPayload() implements CustomPayload {

    public static final Id<ReloadPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "reload"));
    public static final PacketCodec<RegistryByteBuf, ReloadPayload> CODEC =
            PacketCodec.unit(new ReloadPayload());

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
