package gg.echelon.harbor.client.render;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.feature.EyesFeatureRenderer;
import net.minecraft.client.render.entity.model.CodEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.passive.SchoolingFishEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * POISSONS DES PROFONDEURS — modèle cod vanilla, peau sombre custom +
 * couche ÉMISSIVE (photophores qui brillent dans le noir des abysses).
 */
public class DeepFishRenderer extends MobEntityRenderer<SchoolingFishEntity, CodEntityModel<SchoolingFishEntity>> {

    private final Identifier texture;
    private final float scale;

    public DeepFishRenderer(EntityRendererFactory.Context ctx, String name, float scale) {
        super(ctx, new CodEntityModel<>(ctx.getPart(EntityModelLayers.COD)), 0.25f * scale);
        this.texture = Identifier.of("harbor", "textures/entity/" + name + ".png");
        this.scale = scale;
        Identifier glow = Identifier.of("harbor", "textures/entity/" + name + "_glow.png");
        this.addFeature(new EyesFeatureRenderer<>(this) {
            private final RenderLayer LAYER = RenderLayer.getEyes(glow);
            @Override
            public RenderLayer getEyesTexture() { return LAYER; }
        });
    }

    @Override
    public Identifier getTexture(SchoolingFishEntity entity) { return texture; }

    @Override
    protected void scale(SchoolingFishEntity entity, MatrixStack matrices, float amount) {
        matrices.scale(scale, scale, scale);
    }

    @Override
    protected void setupTransforms(SchoolingFishEntity entity, MatrixStack matrices,
                                   float animationProgress, float bodyYaw, float tickDelta, float sc) {
        super.setupTransforms(entity, matrices, animationProgress, bodyYaw, tickDelta, sc);
        // même roulis que le cod vanilla : à plat hors de l'eau
        float rot = 4.3f * MathHelper.sin(0.6f * animationProgress);
        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(rot));
        if (!entity.isTouchingWater()) {
            matrices.translate(0.1f, 0.1f, -0.1f);
            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(90.0f));
        }
    }
}
