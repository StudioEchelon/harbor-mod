package gg.echelon.harbor.client;

import net.minecraft.util.math.BlockPos;

import java.util.List;

/** État client des portails de donjon (rempli par PortalSyncPayload). */
public final class ClientPortals {

    public record P(BlockPos pos, float yaw, String name, int difficulty, float charge) {}

    public static volatile List<P> LIST = List.of();

    private ClientPortals() {}
}
