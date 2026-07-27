package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.TractorEntity;
import net.minecraft.client.model.ModelData;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.model.ModelPartBuilder;
import net.minecraft.client.model.ModelPartData;
import net.minecraft.client.model.ModelTransform;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * TRACTEUR — modèle 3D fait main : châssis, capot moteur avec calandre et pot
 * d'échappement, siège + dossier, colonne de direction et volant, 2 GROSSES
 * roues arrière + 2 petites roues avant qui TOURNENT en roulant.
 *
 * <p>uv SYNCHRONES avec {@code scratch_texgen_agri/AgriTexGen.java} (atlas
 * 128×64) : châssis uv(0,0) 10×4×24 · capot uv(70,0) 8×7×10 ·
 * siège uv(0,29) 8×2×8 · dossier uv(34,29) 8×7×2 · colonne uv(56,29) 2×8×2 ·
 * volant uv(66,29) 6×1×4 · pot uv(88,29) 2×7×2 · roue AR uv(0,40) 3×12×12 ·
 * roue AV uv(32,40) 3×7×7.</p>
 *
 * <p>La rotation des roues vient de l'odomètre synchronisé par l'entité :
 * angle = distance / rayon, donc les roues ne patinent jamais et les petites
 * tournent visiblement plus vite que les grosses.</p>
 */
public class TractorRenderer extends EntityRenderer<TractorEntity> {

    private static final Identifier TEXTURE = Identifier.of("harbor", "textures/entity/tractor.png");

    /** rayons en pixels de modèle (1 px = 1/16 bloc). */
    private static final float REAR_RADIUS = 6f, FRONT_RADIUS = 3.5f;

    private final ModelPart root;
    private final ModelPart rearLeft, rearRight, frontLeft, frontRight;

    public TractorRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.7f;
        this.root = buildModel();
        this.rearLeft = root.getChild("wheel_rear_left");
        this.rearRight = root.getChild("wheel_rear_right");
        this.frontLeft = root.getChild("wheel_front_left");
        this.frontRight = root.getChild("wheel_front_right");
    }

    /** géométrie : y=0 au sol, le tracteur regarde vers -Z. */
    private static ModelPart buildModel() {
        ModelData data = new ModelData();
        ModelPartData r = data.getRoot();

        // châssis + capot + pot d'échappement, en une seule pièce fixe
        r.addChild("chassis", ModelPartBuilder.create()
                .uv(0, 0).cuboid(-5f, -11f, -12f, 10f, 4f, 24f)
                .uv(70, 0).cuboid(-4f, -17f, -12f, 8f, 7f, 10f)
                .uv(88, 29).cuboid(-1f, -23f, -10f, 2f, 7f, 2f),
                ModelTransform.NONE);

        // poste de conduite
        r.addChild("seat", ModelPartBuilder.create()
                .uv(0, 29).cuboid(-4f, -14f, 0f, 8f, 2f, 8f)
                .uv(34, 29).cuboid(-4f, -20f, 6f, 8f, 7f, 2f),
                ModelTransform.NONE);
        r.addChild("column", ModelPartBuilder.create()
                .uv(56, 29).cuboid(-1f, -18f, -4f, 2f, 8f, 2f)
                .uv(66, 29).cuboid(-3f, -19f, -5f, 6f, 1f, 4f),
                ModelTransform.NONE);

        // roues : pivot au centre de l'essieu, elles tournent autour de X
        r.addChild("wheel_rear_left", ModelPartBuilder.create()
                .uv(0, 40).cuboid(-1.5f, -6f, -6f, 3f, 12f, 12f),
                ModelTransform.pivot(6.5f, -6f, 7f));
        r.addChild("wheel_rear_right", ModelPartBuilder.create()
                .uv(0, 40).cuboid(-1.5f, -6f, -6f, 3f, 12f, 12f),
                ModelTransform.pivot(-6.5f, -6f, 7f));
        r.addChild("wheel_front_left", ModelPartBuilder.create()
                .uv(32, 40).cuboid(-1.5f, -3.5f, -3.5f, 3f, 7f, 7f),
                ModelTransform.pivot(5.5f, -3.5f, -9f));
        r.addChild("wheel_front_right", ModelPartBuilder.create()
                .uv(32, 40).cuboid(-1.5f, -3.5f, -3.5f, 3f, 7f, 7f),
                ModelTransform.pivot(-5.5f, -3.5f, -9f));

        return TexturedModelData.of(data, 128, 64).createModel();
    }

    @Override
    public void render(TractorEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);

        // odomètre en BLOCS → angle de roue (rayon converti en blocs)
        float dist = e.odometer();
        rearLeft.pitch = rearRight.pitch = dist / (REAR_RADIUS / 16f);
        frontLeft.pitch = frontRight.pitch = dist / (FRONT_RADIUS / 16f);

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevYaw, e.getYaw());

        matrices.push();
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - bodyYaw));
        matrices.scale(-1f, -1f, 1f);

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEXTURE));
        root.render(matrices, vc, light, OverlayTexture.DEFAULT_UV);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(TractorEntity entity) { return TEXTURE; }
}
