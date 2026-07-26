package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.KrakenEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Kraken 15 blocs : émersion dramatique, respiration, houle propre (tangage
 * lent), torsion des tentacules (twist Y oscillant), écrasement au slam.
 */
public class KrakenRenderer extends EntityRenderer<KrakenEntity> {

    private static final float[][] MESH = MeshRenderer.load("kraken");
    private static final Identifier TEX = Identifier.of("harbor", "textures/item/kraken_palette.png");

    public KrakenRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 5f;
    }

    @Override
    public void render(KrakenEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();

        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 1.3;

        // ÉMERSION : il surgit des profondeurs sur 4 s
        float age = e.age + tickDelta;
        if (age < 80f) {
            float em = age / 80f;
            float ease = em * em * (3 - 2 * em);
            matrices.translate(0, -13f * (1 - ease), 0);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(220f * (1 - ease)));
        }

        // MORT : il sombre en vrillant
        if (e.deathTime > 0) {
            float dp = Math.min(1f, (e.deathTime + tickDelta) / 20f);
            matrices.translate(0, -9f * dp * dp, 0);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f * dp));
        }

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));

        // vie : bob + tangage + torsion des tentacules + respiration
        matrices.translate(0, 0.5 * Math.sin(t * 0.7), 0);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float) Math.sin(t * 0.5) * 3f));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 0.62 + 1.3) * 3f));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) Math.sin(t * 0.35) * 9f));
        float br = 1f + 0.035f * (float) Math.sin(t * 1.1);
        matrices.scale(br, 1f / br, br);

        boolean hurt = e.hurtTime > 0;
        MeshRenderer.renderRaw(matrices, consumers, hurt ? 0xF000F0 : light, MESH, TEX, false);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(KrakenEntity entity) { return TEX; }
}
