package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.item.ItemStack;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * S2C : réponse compacte à {@link WailaRequestPayload}.
 *
 * <p>Tout est optionnel — {@code -1} = « non applicable » :</p>
 * <ul>
 *   <li>{@code progress}/{@code progressMax} : machine en cours (tamis, grill…) ;</li>
 *   <li>{@code used}/{@code total} : emplacements occupés d'un conteneur ;</li>
 *   <li>{@code current} : la pile en cours de transformation (peut être vide).</li>
 * </ul>
 */
public record WailaDataPayload(BlockPos pos, int progress, int progressMax,
                               int used, int total, ItemStack current) implements CustomPayload {

    public static final Id<WailaDataPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "waila_data"));

    public static final PacketCodec<RegistryByteBuf, WailaDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBlockPos(p.pos);
                buf.writeVarInt(p.progress + 1);      // +1 : -1 encodable en VarInt court
                buf.writeVarInt(p.progressMax + 1);
                buf.writeVarInt(p.used + 1);
                buf.writeVarInt(p.total + 1);
                ItemStack.OPTIONAL_PACKET_CODEC.encode(buf, p.current);
            },
            buf -> new WailaDataPayload(buf.readBlockPos(),
                    buf.readVarInt() - 1, buf.readVarInt() - 1,
                    buf.readVarInt() - 1, buf.readVarInt() - 1,
                    ItemStack.OPTIONAL_PACKET_CODEC.decode(buf)));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
