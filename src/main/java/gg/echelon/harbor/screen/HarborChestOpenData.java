package gg.echelon.harbor.screen;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.util.math.BlockPos;

/** Payload d'ouverture des coffres progressifs : position + taille de grille
 *  (cols×rows), envoyé au client via l'ExtendedScreenHandlerType. */
public record HarborChestOpenData(BlockPos pos, int cols, int rows) {

    public static final PacketCodec<RegistryByteBuf, HarborChestOpenData> PACKET_CODEC =
            PacketCodec.tuple(
                    BlockPos.PACKET_CODEC, HarborChestOpenData::pos,
                    PacketCodecs.VAR_INT, HarborChestOpenData::cols,
                    PacketCodecs.VAR_INT, HarborChestOpenData::rows,
                    HarborChestOpenData::new);
}
