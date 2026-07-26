package gg.echelon.harbor.network;

import gg.echelon.harbor.Harbor;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

/**
 * C2S : « que contient le bloc que je vise ? »
 *
 * <p>Le client n'a PAS l'inventaire ni la progression d'un BlockEntity qu'il
 * n'a jamais ouvert (les machines Harbor ne poussent rien au client). Le HUD
 * WAILA demande donc l'info à la demande — et seulement à la demande :
 * une requête toutes les {@code WailaHud.POLL_MS} au maximum, uniquement
 * quand la cible est un conteneur/une machine. Jamais par frame.</p>
 */
public record WailaRequestPayload(BlockPos pos) implements CustomPayload {

    public static final Id<WailaRequestPayload> ID =
            new Id<>(Identifier.of(Harbor.MOD_ID, "waila_request"));

    public static final PacketCodec<RegistryByteBuf, WailaRequestPayload> CODEC = PacketCodec.of(
            (p, buf) -> buf.writeBlockPos(p.pos),
            buf -> new WailaRequestPayload(buf.readBlockPos()));

    @Override public Id<? extends CustomPayload> getId() { return ID; }
}
