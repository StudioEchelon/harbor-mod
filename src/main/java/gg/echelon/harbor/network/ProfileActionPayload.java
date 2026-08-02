package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Choix du joueur dans l'écran de profil. */
public record ProfileActionPayload(byte op, int tint, String skin) implements CustomPayload {

    public static final byte OP_TINT = 0, OP_SKIN = 1;

    public static final CustomPayload.Id<ProfileActionPayload> ID =
            new CustomPayload.Id<>(Identifier.of(Harbor.MOD_ID, "profile_action"));

    public static final PacketCodec<RegistryByteBuf, ProfileActionPayload> CODEC =
            PacketCodec.of((value, buf) -> {
                buf.writeByte(value.op());
                buf.writeInt(value.tint());
                buf.writeString(value.skin() == null ? "" : value.skin(), 256);
            }, buf -> new ProfileActionPayload(buf.readByte(), buf.readInt(), buf.readString(256)));

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
