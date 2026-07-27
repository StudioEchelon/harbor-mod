package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.client.render.LighthouseRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;

/**
 * Câblage client du PHARE DÉFENSIF — fichier séparé de {@link HarborClient}
 * (fichier partagé sous pression) : BER de la tour + layer cutout pour la base
 * (le bloc est nonOpaque).
 */
public final class HarborLighthouseClient {

    private HarborLighthouseClient() {}

    public static void init() {
        BlockEntityRendererFactories.register(HarborNewItems.LIGHTHOUSE_BE,
                ctx -> new LighthouseRenderer());
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE
                .putBlock(HarborNewItems.LIGHTHOUSE, RenderLayer.getCutout());
    }
}
