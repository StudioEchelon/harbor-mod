package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : action sur les ACCESSOIRES. {@code op} : 0 = équiper l'accessoire de
 * l'indice d'inventaire {@code index}, 1 = retirer l'emplacement {@code index}
 * (ordinal de {@code Accessories.Slot}), 2 = refresh. Le serveur revérifie
 * TOUT (l'item est bien un accessoire, l'emplacement est libre, l'indice est
 * dans les bornes) : le client ne fait que proposer.
 */
public record AccessoryActionPayload(byte op, int index) implements CustomPayload {

    public static final byte OP_EQUIP = 0;
    public static final byte OP_UNEQUIP = 1;
    public static final byte OP_REFRESH = 2;

    public static final Id<AccessoryActionPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "accessory_action"));

    public static final PacketCodec<RegistryByteBuf, AccessoryActionPayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeVarInt(p.index); },
            buf -> new AccessoryActionPayload(buf.readByte(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
