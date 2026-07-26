package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/** S2C : état complet de la plateforme offshore pour la console de gestion. */
public record OffshoreDataPayload(BlockPos pos, int level, int barrels, int capacity,
                                  int ratePerMin, int coinPerBarrel, long coins,
                                  int upgradeCost) implements CustomPayload {

    public static final Id<OffshoreDataPayload> ID = new Id<>(Identifier.of(Harbor.MOD_ID, "offshore_data"));

    public static final PacketCodec<RegistryByteBuf, OffshoreDataPayload> CODEC = PacketCodec.of(
            (p, buf) -> {
                buf.writeBlockPos(p.pos);
                buf.writeVarInt(p.level);
                buf.writeVarInt(p.barrels);
                buf.writeVarInt(p.capacity);
                buf.writeVarInt(p.ratePerMin);
                buf.writeVarInt(p.coinPerBarrel);
                buf.writeVarLong(p.coins);
                buf.writeVarInt(p.upgradeCost);
            },
            buf -> new OffshoreDataPayload(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarLong(), buf.readVarInt()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
