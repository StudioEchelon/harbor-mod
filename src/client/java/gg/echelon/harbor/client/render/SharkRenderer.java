package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.SharkEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/** Requin : mesh Meshy + ondulation de nage procédurale (lacet + roulis). */
public class SharkRenderer extends EntityRenderer<SharkEntity> {

    private static final float[][] MESH = MeshRenderer.load("shark");
    private static final Identifier TEX = Identifier.of("harbor", "textures/item/shark_palette.png");

    public SharkRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.9f;
    }

    @Override
    public void render(SharkEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();
        matrices.translate(0, 0.55f, 0);   // centre du corps

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pitch));

        // nage : ondulation de lacet (queue qui balaye) + roulis léger,
        // cadence liée à la vitesse
        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 0.9;
        float spd = (float) e.getVelocity().horizontalLength();
        float rate = 4.5f + spd * 22f;
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) Math.sin(t * rate) * (5f + spd * 16f)));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * rate * 0.5f) * 3f));

        boolean hurt = e.hurtTime > 0;
        MeshRenderer.renderRaw(matrices, consumers, hurt ? 0xF000F0 : light, MESH, TEX, false);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(SharkEntity entity) { return TEX; }
}
