package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : bandeau/toast SDF court affiché près de la hotbar (icône + libellé,
 * liseré accent). Confirmations d'action « moddées » : home posé, heal, régime,
 * gamemode, vol… Le client traduit {@code key} (avec {@code arg} optionnel).
 * Envoi ÉVÉNEMENTIEL uniquement.
 */
public record ToastPayload(String icon, String key, String arg, int accent, int ms)
        implements CustomPayload {

    public static final Id<ToastPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "toast"));

    public static final PacketCodec<RegistryByteBuf, ToastPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeString(p.icon, 8);
                buf.writeString(p.key, 96);
                buf.writeString(p.arg, 64);
                buf.writeVarInt(p.accent);
                buf.writeVarInt(p.ms);
            },
            buf -> new ToastPayload(buf.readString(8), buf.readString(96), buf.readString(64),
                    buf.readVarInt(), buf.readVarInt()));

    public ToastPayload(String icon, String key, int accent) {
        this(icon, key, "", accent, 2600);
    }

    public ToastPayload(String icon, String key, String arg, int accent) {
        this(icon, key, arg, accent, 2600);
    }

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
