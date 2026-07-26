package gg.echelon.harbor.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

/** Câblage client de la maniabilité des armes à feu : rendu des fx de tir
 *  (flash, tracers, décals). Le reste (ADS/FOV/réticule/kick) passe par les
 *  mixins Gun* — voir GunFeel. */
public class HarborGunsClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        WorldRenderEvents.AFTER_ENTITIES.register(gg.echelon.harbor.client.fx.GunFx::render);
    }
}
