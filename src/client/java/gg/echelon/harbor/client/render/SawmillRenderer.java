package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.SawmillBlockEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.RotationAxis;

/**
 * SCIE AUTOMATIQUE — le bâti et le carter moteur sont un modèle JSON ; ce BER
 * dessine la LAME CIRCULAIRE : un disque de 16 segments dressé dans le plan de
 * coupe, denté sur la jante, qui tourne vite quand un arbre est en vue.
 *
 * La lame suit l'orientation du bloc : son plan contient toujours la direction
 * de travail (yaw = 180° − {@code facing.asRotation()}, l'inverse de la
 * rotation « y » des blockstates).
 */
public class SawmillRenderer implements BlockEntityRenderer<SawmillBlockEntity> {

    private static final Identifier TEX_BLADE =
            Identifier.of("harbor", "textures/block/sawmill_blade.png");

    /** tours par seconde de la lame en marche. */
    private static final float RPS = 3.0f;
    private static final float RADIUS = 0.34f;
    private static final float HALF_THICK = 0.018f;
    /** hauteur de l'axe au-dessus de la table (table = 9/16). */
    private static final float AXIS_Y = 0.72f;
    private static final int TEETH = 12;

    /** la jante de la lame dépasse d'un poil au-dessus du cube du bloc. */
    @Override public boolean rendersOutsideBoundingBox(SawmillBlockEntity be) { return true; }
    @Override public int getRenderDistance() { return 48; }

    @Override
    public void render(SawmillBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        boolean on = be.working();
        long ms = Util.getMeasuringTimeMs() % 3_600_000L;
        float spin = on ? (ms * 0.001f * RPS * 360f) % 360f : 0f;

        Direction facing = be.getCachedState().contains(Properties.HORIZONTAL_FACING)
                ? be.getCachedState().get(Properties.HORIZONTAL_FACING) : Direction.NORTH;

        VertexConsumer buf = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_BLADE));

        matrices.push();
        matrices.translate(0.5f, AXIS_Y, 0.5f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - facing.asRotation()));
        // bascule le disque à la verticale (normale = X local), puis le fait tourner
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(90f));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));

        // ── corps de lame : galette fine à 16 segments, visible des deux côtés ──
        MachineParts.cylinder(matrices, buf, 0f, 0f, -HALF_THICK, HALF_THICK, RADIUS, 16,
                255, 255, 255, 255, light, overlay);

        // ── denture : 12 dents sur la jante ───────────────────────────────
        for (int i = 0; i < TEETH; i++) {
            matrices.push();
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(i * (360f / TEETH)));
            MachineParts.box(matrices, buf, -0.030f, -HALF_THICK, RADIUS - 0.01f,
                    0.030f, HALF_THICK, RADIUS + 0.045f,
                    240, 240, 248, 255, light, overlay);
            matrices.pop();
        }

        // ── moyeu ─────────────────────────────────────────────────────────
        MachineParts.cylinder(matrices, buf, 0f, 0f, -0.045f, 0.045f, 0.075f, 8,
                180, 180, 190, 255, light, overlay);
        matrices.pop();
    }
}
