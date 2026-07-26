package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.CrateBlockEntity;
import gg.echelon.harbor.client.fx.CrateFx;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;

/**
 * Crate à clé rendue avec le coffre au trésor pirate (mesh Meshy AI).
 *
 * Le mesh est partitionné UNE SEULE FOIS au chargement en deux blocs de triangles :
 *   - BASE : le corps du coffre (centroïde Y sous le joint du couvercle)
 *   - LID  : le couvercle bombé (au-dessus du joint)
 * Le couvercle pivote autour d'une charnière à l'arrière (lerp d'angle piloté par
 * {@link CrateFx#lidAngle}) : léger tremblement pendant la roulette, ouverture franche
 * à la révélation, puis refermeture. Zéro allocation par frame — les tableaux de tris
 * et les offsets géométriques sont cachés en statique ; l'animation n'est qu'un float.
 *
 * Rendu en UNE seule passe / un seul RenderLayer (EntityCutoutNoCull via renderRaw) :
 * base puis couvercle partagent le même VertexConsumer, jamais entrelacé avec un autre.
 * La roulette au-dessus (CrateFx) vit dans une passe WorldRenderEvents distincte.
 */
public class CrateRenderer implements BlockEntityRenderer<CrateBlockEntity> {

    public static final Identifier TEX = Identifier.of("harbor", "textures/block/pirate_chest.png");

    /** Tous les triangles (utilisé pour le rendu item, couvercle fermé). */
    public static final float[][] MESH = MeshRenderer.load("pirate_chest");

    // joint couvercle / corps, en unités mesh (Y va de ~-5.45 à ~5.45)
    private static final float SEAM_Y = 1.2f;
    // charnière : arête haut-arrière (max Z), exprimée en unités BLOC (÷16 comme renderRaw)
    private static final float HINGE_Y = SEAM_Y / 16f;
    private static final float HINGE_Z;
    // offset vertical pour poser le fond du coffre sur le sol (min Y ramené à 0)
    private static final float GROUND_OFF;
    // le mesh brut ne remplit que ~0.68 bloc : on l'agrandit pour un vrai coffre
    // au trésor imposant qui déborde légèrement du cube. Tout (mesh, charnière,
    // pose au sol) vit dans l'espace scalé → l'anim du couvercle reste cohérente.
    private static final float SCALE = 1.6f;

    private static final float[][] BASE;
    private static final float[][] LID;

    static {
        float minY = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        int nLid = 0;
        for (float[] t : MESH) {
            for (int k = 0; k < 3; k++) {
                minY = Math.min(minY, t[k * 5 + 1]);
                maxZ = Math.max(maxZ, t[k * 5 + 2]);
            }
            float cy = (t[1] + t[6] + t[11]) / 3f;
            if (cy > SEAM_Y) nLid++;
        }
        HINGE_Z = maxZ / 16f;
        GROUND_OFF = -minY / 16f;
        float[][] lid = new float[nLid][];
        float[][] base = new float[MESH.length - nLid][];
        int li = 0, bi = 0;
        for (float[] t : MESH) {
            float cy = (t[1] + t[6] + t[11]) / 3f;
            if (cy > SEAM_Y) lid[li++] = t; else base[bi++] = t;
        }
        LID = lid;
        BASE = base;
    }

    @Override
    public void render(CrateBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        matrices.push();
        // fond posé sur le sol APRÈS agrandissement (GROUND_OFF est en unités bloc
        // non-scalées, donc ×SCALE), puis scale : charnière et couvercle scalent avec.
        matrices.translate(0.5f, GROUND_OFF * SCALE, 0.5f);
        matrices.scale(SCALE, SCALE, SCALE);

        // corps : statique
        MeshRenderer.renderRaw(matrices, consumers, light, BASE, TEX, false);

        // couvercle : pivote autour de la charnière arrière
        float angle = CrateFx.lidAngle(be.getPos());
        if (angle != 0f) {
            matrices.push();
            matrices.translate(0f, HINGE_Y, HINGE_Z);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-angle));
            matrices.translate(0f, -HINGE_Y, -HINGE_Z);
            MeshRenderer.renderRaw(matrices, consumers, light, LID, TEX, false);
            matrices.pop();
        } else {
            MeshRenderer.renderRaw(matrices, consumers, light, LID, TEX, false);
        }
        matrices.pop();
    }
}
