package gg.echelon.harbor.game;

import gg.echelon.harbor.block.OffshoreRigBlockEntity;
import gg.echelon.harbor.network.OffshoreActionPayload;
import gg.echelon.harbor.network.OffshoreDataPayload;
import gg.echelon.harbor.network.OffshoreHudPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

/** Réseau de la plateforme offshore : console récolte/amélioration. */
public final class Offshore {

    private Offshore() {}

    public static void init() {
        PayloadTypeRegistry.playS2C().register(OffshoreDataPayload.ID, OffshoreDataPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(OffshoreHudPayload.ID, OffshoreHudPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(OffshoreActionPayload.ID, OffshoreActionPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(OffshoreActionPayload.ID, (payload, ctx) -> {
            var pl = ctx.player();
            if (payload.pos().getSquaredDistance(pl.getBlockPos()) > 10 * 10) return;
            if (pl.getServerWorld().getBlockEntity(payload.pos()) instanceof OffshoreRigBlockEntity be) {
                if (payload.op() == 0) be.collect(pl);
                else be.upgrade(pl);
            }
        });
    }
}
