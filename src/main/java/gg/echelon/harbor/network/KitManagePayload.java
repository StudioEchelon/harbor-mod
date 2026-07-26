package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * C2S : actions de gestion des kits depuis l'écran /kits (staff). {@code op} :
 * <ul>
 *   <li>1 = ouvrir l'éditeur GUI du kit {@code name} (création si inexistant) ;</li>
 *   <li>2 = supprimer le kit {@code name}.</li>
 * </ul>
 * Le serveur re-vérifie systématiquement {@code harbor.kit.manage}.
 */
public record KitManagePayload(byte op, String name) implements CustomPayload {

    public static final Id<KitManagePayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "kit_manage"));

    public static final PacketCodec<RegistryByteBuf, KitManagePayload> CODEC = PacketCodec.of(
            (p, buf) -> { buf.writeByte(p.op); buf.writeString(p.name); },
            buf -> new KitManagePayload(buf.readByte(), buf.readString()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
