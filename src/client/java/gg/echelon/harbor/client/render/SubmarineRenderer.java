package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.SubmarineEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Sous-marin rendu avec le vrai mesh 3D (submarine.mesh.json + submarine.png).
 * Le mesh est centré sur l'origine (~1,6 bloc de long sur +Z), on le relève à
 * mi-hauteur de coque et on l'oriente sur le cap/tangage de l'entité, avec un
 * léger roulis vivant. Le même mesh sert au rendu de l'item (GUI/main/sol).
 */
public class SubmarineRenderer extends EntityRenderer<SubmarineEntity> {

    private static final Identifier TEX =
            Identifier.of("harbor", "textures/item/submarine.png");
    /** mesh chargé une seule fois, partagé entité + item. */
    private static float[][] MESH;

    public SubmarineRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.9f;
    }

    private static float[][] mesh() {
        if (MESH == null) MESH = MeshRenderer.load("submarine");
        return MESH;
    }

    @Override
    public void render(SubmarineEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevYaw, e.getYaw());
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pitch));

        // léger tangage vivant (le courant berce la coque)
        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 0.7;
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 0.8) * 1.5f));

        renderMesh(matrices, consumers, light);
        matrices.pop();
    }

    /**
     * Le mesh, réutilisable (entité + rendu item GUI/main). L'origine du mesh est
     * son centre ; on le relève de ~0,7 bloc pour poser la coque sur le sol/l'eau.
     * NB orientation : le grand axe du mesh est sur Z. Si le nez pointe à l'envers
     * à l'écran, ajouter un RotationAxis.POSITIVE_Y.rotationDegrees(180) ici.
     */
    public static void renderMesh(MatrixStack matrices, VertexConsumerProvider consumers, int light) {
        matrices.push();
        matrices.translate(0, 0.7f, 0);
        MeshRenderer.renderRaw(matrices, consumers, light, mesh(), TEX, false);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(SubmarineEntity entity) { return TEX; }
}
