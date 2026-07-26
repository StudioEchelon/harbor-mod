package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * S2C : profondeur du joueur + niveau de danger de pression (HUD d'alerte).
 * danger : 0 = rien · 1 = ça devient profond · 2 = dégâts joueur
 *          3 = protégé par le sous-marin · 4 = la coque prend des dégâts
 */
public record PressurePayload(int depth, int danger) implements CustomPayload {

    public static final Id<PressurePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "pressure"));

    public static final PacketCodec<RegistryByteBuf, PressurePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeVarInt(p.depth); buf.writeByte(p.danger); },
            buf -> new PressurePayload(buf.readVarInt(), buf.readByte()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
