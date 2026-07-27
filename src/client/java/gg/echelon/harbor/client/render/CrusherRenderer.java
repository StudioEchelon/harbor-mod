package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.CrusherBlockEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.RotationAxis;

/**
 * CONCASSEUR — la cuve est un modèle JSON ; ce BER dessine les DEUX ROULEAUX
 * hexagonaux qui tournent EN SENS INVERSE au fond de la cuve (le minerai passe
 * entre les deux), plus leurs deux flasques d'axe.
 *
 * Angle sur l'horloge réelle (même parti pris que le phare et la foreuse).
 */
public class CrusherRenderer implements BlockEntityRenderer<CrusherBlockEntity> {

    private static final Identifier TEX_ROLLER =
            Identifier.of("harbor", "textures/block/crusher_roller.png");

    /** tours par seconde des rouleaux en marche. */
    private static final float RPS = 1.1f;
    /** demi-longueur des rouleaux (axe X). */
    private static final float HALF_LEN = 0.38f;
    private static final float RADIUS = 0.155f;
    /** hauteur des axes dans la cuve. */
    private static final float AXIS_Y = 0.60f;

    @Override public int getRenderDistance() { return 48; }

    @Override
    public void render(CrusherBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        boolean on = be.working();
        long ms = Util.getMeasuringTimeMs() % 3_600_000L;
        float spin = on ? (ms * 0.001f * RPS * 360f) % 360f : 0f;

        VertexConsumer buf = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_ROLLER));

        roller(matrices, buf, 0.335f, spin, light, overlay);      // rouleau avant
        roller(matrices, buf, 0.665f, -spin, light, overlay);     // rouleau arrière, sens inverse
    }

    /** un rouleau d'axe X, centré en (0.5, AXIS_Y, z), tournant de {@code spin} degrés. */
    private static void roller(MatrixStack ms, VertexConsumer buf, float z, float spin,
                               int light, int overlay) {
        ms.push();
        ms.translate(0.5f, AXIS_Y, z);
        // bascule l'axe local Y sur l'axe X du monde, puis fait tourner autour
        ms.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(90f));
        ms.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));
        MachineParts.cylinder(ms, buf, 0f, 0f, -HALF_LEN, HALF_LEN, RADIUS, 6,
                255, 255, 255, 255, light, overlay);
        // arêtes de broyage : 3 nervures qui rendent la rotation lisible
        for (int i = 0; i < 3; i++) {
            ms.push();
            ms.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(i * 60f));
            MachineParts.box(ms, buf, -0.022f, -HALF_LEN, RADIUS - 0.02f,
                    0.022f, HALF_LEN, RADIUS + 0.028f,
                    255, 255, 255, 255, light, overlay);
            ms.pop();
        }
        // flasques d'axe aux deux bouts
        MachineParts.cylinder(ms, buf, 0f, 0f, HALF_LEN, HALF_LEN + 0.06f, 0.045f, 6,
                190, 190, 200, 255, light, overlay);
        MachineParts.cylinder(ms, buf, 0f, 0f, -HALF_LEN - 0.06f, -HALF_LEN, 0.045f, 6,
                190, 190, 200, 255, light, overlay);
        ms.pop();
    }
}
