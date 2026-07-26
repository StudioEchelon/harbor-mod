package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.CannonBlockEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;

/**
 * Canon de bord posé, rendu 3D avec le mesh pirate (Meshy AI) « comme une
 * entité » : orientation FINE (yaw float) + inclinaison (pitch float) lues
 * dans le CannonBlockEntity synchronisé.
 *
 * Une seule passe / un seul RenderLayer (EntityCutoutNoCull via renderRaw) :
 * jamais entrelacé avec un autre VertexConsumer. Zéro allocation par frame —
 * le mesh et l'Identifier de texture sont cachés en statique, le rendu ne fait
 * que pousser des matrices de rotation.
 */
public class CannonRenderer implements BlockEntityRenderer<CannonBlockEntity> {

    public static final Identifier TEX = Identifier.of("harbor", "textures/item/cannon_item.png");
    public static final float[][] MESH = MeshRenderer.load("cannon");

    // léger agrandissement pour la présence (cohérence avec la crate)
    private static final float SCALE = 1.15f;
    // pose le bas du canon sur le sol : min Y du mesh ≈ -7.495 unités → ÷16
    private static final float GROUND_OFF;
    static {
        float minY = Float.POSITIVE_INFINITY;
        for (float[] t : MESH) {
            minY = Math.min(minY, Math.min(t[1], Math.min(t[6], t[11])));
        }
        GROUND_OFF = -minY / 16f;
    }

    @Override
    public void render(CannonBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        matrices.push();
        // centré dans le bloc, posé au sol (offset ×SCALE avant le scale)
        matrices.translate(0.5f, GROUND_OFF * SCALE, 0.5f);
        matrices.scale(SCALE, SCALE, SCALE);
        // cap horizontal fin (l'axe du tube est +Z à yaw=0)
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-be.getYaw()));
        // inclinaison : la bouche (+Z) monte quand le pitch augmente
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-be.getPitch()));
        MeshRenderer.renderRaw(matrices, consumers, light, MESH, TEX, false);
        matrices.pop();
    }
}
