package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborAgriculture;
import gg.echelon.harbor.client.render.CrowRenderer;
import gg.echelon.harbor.client.render.TractorRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;

/**
 * Câblage CLIENT du chantier AGRICULTURE : les deux entités à modèle 3D fait
 * main (corbeau, tracteur). Le totem et l'épouvantail sont de simples modèles
 * de bloc JSON — aucun renderer nécessaire.
 *
 * <p>Appelé par une ligne unique dans {@code HarborClient.onInitializeClient()}.</p>
 */
public final class HarborAgricultureClient {

    private HarborAgricultureClient() {}

    public static void init() {
        EntityRendererRegistry.register(HarborAgriculture.CROW, CrowRenderer::new);
        EntityRendererRegistry.register(HarborAgriculture.TRACTOR, TractorRenderer::new);
    }
}
