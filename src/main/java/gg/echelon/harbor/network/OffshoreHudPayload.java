package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * S2C compact : état de récolte pour le HUD flottant au-dessus de la plateforme.
 * Émis uniquement aux joueurs proches et seulement quand l'affichage change
 * (jamais par tick brut).
 */
public record OffshoreHudPayload(BlockPos pos, int level, int barrels, int capacity,
                                 int ratePerMin, boolean full) implements CustomPayload {

    public static final Id<OffshoreHudPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "offshore_hud"));

    public static final PacketCodec<RegistryByteBuf, OffshoreHudPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBlockPos(p.pos);
                buf.writeByte(p.level);
                buf.writeVarInt(p.barrels);
                buf.writeVarInt(p.capacity);
                buf.writeVarInt(p.ratePerMin);
                buf.writeBoolean(p.full);
            },
            buf -> new OffshoreHudPayload(buf.readBlockPos(), buf.readByte(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
