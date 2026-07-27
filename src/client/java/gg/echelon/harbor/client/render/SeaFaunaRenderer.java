package gg.echelon.harbor.client.render;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Renderer GÉNÉRIQUE mesh (voir {@link SharkRenderer}) pour la faune Harbor :
 * charge un mesh triangulé + palette, ondulation de nage procédurale
 * (lacet + roulis liés à la vitesse). Réutilisé par les 12 mobs aquatiques —
 * chacun n'a qu'à fournir son nom de mesh/texture et sa hauteur de centre.
 */
public class SeaFaunaRenderer<T extends LivingEntity> extends EntityRenderer<T> {

    private final float[][] mesh;
    private final Identifier tex;
    private final float centerY;
    private final float swaySpeed, swayAmp;

    public SeaFaunaRenderer(EntityRendererFactory.Context ctx, String meshName, String texName,
                            float centerY, float swaySpeed, float swayAmp, float shadow) {
        super(ctx);
        this.mesh = MeshRenderer.load(meshName);
        this.tex = Identifier.of("harbor", "textures/entity/" + texName + ".png");
        this.centerY = centerY;
        this.swaySpeed = swaySpeed;
        this.swayAmp = swayAmp;
        this.shadowRadius = shadow;
    }

    @Override
    public void render(T e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();
        matrices.translate(0, centerY, 0);

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pitch));

        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 0.9;
        float spd = (float) e.getVelocity().horizontalLength();
        float rate = swaySpeed + spd * 20f;
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) Math.sin(t * rate) * (swayAmp + spd * 14f)));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * rate * 0.5f) * (swayAmp * 0.4f)));

        boolean hurt = e.hurtTime > 0;
        MeshRenderer.renderRaw(matrices, consumers, hurt ? 0xF000F0 : light, mesh, tex, false);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(T entity) { return tex; }
}
