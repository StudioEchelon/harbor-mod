package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborRaiders;
import gg.echelon.harbor.client.render.MuncherFishRenderer;
import gg.echelon.harbor.client.render.SeagullRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

/**
 * Rendu des pilleurs (mouette + poisson-glouton).
 * Un seul appel à {@link #initClient()} dans HarborClient — même modèle
 * que HarborSubmarineClient.
 */
public final class HarborRaidersClient {

    private HarborRaidersClient() {}

    public static void initClient() {
        EntityRendererRegistry.register(HarborRaiders.SEAGULL, SeagullRenderer::new);
        EntityRendererRegistry.register(HarborRaiders.MUNCHER, MuncherFishRenderer::new);
    }
}
