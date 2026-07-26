package gg.echelon.harbor.client.render;

import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.model.CodEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.passive.SchoolingFishEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * POISSON-GLOUTON — modèle cod vanilla, échelle 1.3, texture custom
 * harbor:textures/entity/muncher.png (32x32, à générer — copie de
 * DeepFishRenderer SANS la couche émissive).
 */
public class MuncherFishRenderer extends MobEntityRenderer<SchoolingFishEntity, CodEntityModel<SchoolingFishEntity>> {

    private static final Identifier TEXTURE = Identifier.of("harbor", "textures/entity/muncher.png");
    private static final float SCALE = 1.3f;

    public MuncherFishRenderer(EntityRendererFactory.Context ctx) {
        super(ctx, new CodEntityModel<>(ctx.getPart(EntityModelLayers.COD)), 0.25f * SCALE);
    }

    @Override
    public Identifier getTexture(SchoolingFishEntity entity) { return TEXTURE; }

    @Override
    protected void scale(SchoolingFishEntity entity, MatrixStack matrices, float amount) {
        matrices.scale(SCALE, SCALE, SCALE);
    }

    @Override
    protected void setupTransforms(SchoolingFishEntity entity, MatrixStack matrices,
                                   float animationProgress, float bodyYaw, float tickDelta, float sc) {
        super.setupTransforms(entity, matrices, animationProgress, bodyYaw, tickDelta, sc);
        // même roulis que le cod vanilla ; hors de l'eau (en plein saut), il
        // reste orienté nage — c'est un bond volontaire, pas un flop
        float rot = 4.3f * MathHelper.sin(0.6f * animationProgress);
        matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Y.rotationDegrees(rot));
    }
}
