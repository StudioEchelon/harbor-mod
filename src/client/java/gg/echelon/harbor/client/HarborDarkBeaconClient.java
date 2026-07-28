package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.client.render.DarkBeaconRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;

/**
 * Câblage client du PHARE D'OMBRE — même découpage que
 * {@link HarborLighthouseClient} (fichier séparé de {@link HarborClient}, qui
 * est partagé et sous pression) : BER de la tour + layer cutout pour le socle
 * (le bloc est nonOpaque).
 */
public final class HarborDarkBeaconClient {

    private HarborDarkBeaconClient() {}

    public static void init() {
        BlockEntityRendererFactories.register(HarborNewItems.DARK_BEACON_BE,
                ctx -> new DarkBeaconRenderer());
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE
                .putBlock(HarborNewItems.DARK_BEACON, RenderLayer.getCutout());
    }
}
