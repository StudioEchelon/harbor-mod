package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborSubmarine;
import gg.echelon.harbor.client.render.SubmarineRenderer;
import gg.echelon.harbor.network.PressurePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.util.math.RotationAxis;

/**
 * Côté client du sous-marin : rendu de l'entité, rendu de l'item (même mesh),
 * réception du payload de pression et HUD. Un seul appel à {@link #init()}
 * dans HarborClient.onInitializeClient().
 */
public final class HarborSubmarineClient {

    private HarborSubmarineClient() {}

    public static void init() {
        // entité
        EntityRendererRegistry.register(HarborSubmarine.SUBMARINE, SubmarineRenderer::new);

        // item : même mesh low-poly (GUI / main / sol)
        BuiltinItemRendererRegistry.INSTANCE.register(HarborSubmarine.SUBMARINE_ITEM,
                (stack, mode, matrices, consumers, light, overlay) -> {
                    matrices.push();
                    switch (mode) {
                        case GUI -> {
                            matrices.translate(0.5f, 0.22f, 0.5f);
                            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(18));
                            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-55));
                            matrices.scale(0.30f, 0.30f, 0.30f);
                        }
                        case GROUND -> {
                            matrices.translate(0.5f, 0.1f, 0.5f);
                            matrices.scale(0.24f, 0.24f, 0.24f);
                        }
                        case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> {
                            matrices.translate(0.6f, 0.3f, 0.6f);
                            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(35));
                            matrices.scale(0.26f, 0.26f, 0.26f);
                        }
                        default -> {
                            matrices.translate(0.5f, 0.35f, 0.5f);
                            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(60));
                            matrices.scale(0.28f, 0.28f, 0.28f);
                        }
                    }
                    SubmarineRenderer.renderMesh(matrices, consumers, 0xF000F0);
                    matrices.pop();
                });

        // pression : payload → HUD
        ClientPlayNetworking.registerGlobalReceiver(PressurePayload.ID,
                (payload, ctx) -> SubmarineHud.onPressure(payload.depth(), payload.danger()));
        HudRenderCallback.EVENT.register((ctx, tick) -> SubmarineHud.render(ctx));
    }
}
