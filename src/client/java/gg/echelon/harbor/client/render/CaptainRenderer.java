package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.CaptainEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Capitaine Maudit : mesh fantôme Meshy avec anims BAKÉES (marche/course, 8
 * frames chacune) + flottement spectral, rendu translucide émissif (fantôme).
 */
public class CaptainRenderer extends EntityRenderer<CaptainEntity> {

    private static final float[][][] WALK = MeshRenderer.loadFrames("captain_walk");
    private static final Identifier TEX = Identifier.of("harbor", "textures/item/captain_palette.png");

    public CaptainRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.75f;
    }

    @Override
    public void render(CaptainEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-bodyYaw));

        // FANTÔME : pas de cycle de marche — il LÉVITE au-dessus du sol
        double t = (System.nanoTime() % 100_000_000_000L) / 1e9 + e.getId() * 0.7;
        matrices.translate(0, 0.28 + 0.09 * Math.sin(t * 1.6), 0);

        // ÉMERGENCE : il sort du sol en vrillant à l'apparition
        float age = e.age + tickDelta;
        if (age < 30f) {
            float em = age / 30f;
            float ease = em * em * (3 - 2 * em);
            matrices.translate(0, -2.3f * (1 - ease), 0);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(540f * (1 - ease)));
            matrices.scale(0.4f + 0.6f * ease, ease, 0.4f + 0.6f * ease);
        }

        // MORT : il se dissout — vrille lente + enfoncement + rétrécissement
        if (e.deathTime > 0) {
            float dp = Math.min(1f, (e.deathTime + tickDelta) / 20f);
            matrices.translate(0, -1.6f * dp * dp, 0);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(360f * dp));
            float shrink = 1f - 0.6f * dp;
            matrices.scale(shrink, 1f - 0.3f * dp, shrink);
        }

        // ATTAQUE : fente en avant sur le coup (swing de la main)
        float sw = e.getHandSwingProgress(tickDelta);
        if (sw > 0f) {
            float lunge = (float) Math.sin(sw * Math.PI);
            matrices.translate(0, -0.12f * lunge, -0.28f * lunge);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(22f * lunge));
        }

        // SLAM : écrasement au moment de l'onde de choc
        double slamAge = (System.nanoTime() - gg.echelon.harbor.client.fx.WaveFx.lastSlamNanos) / 1e9;
        if (slamAge >= 0 && slamAge < 0.45) {
            float sp2 = (float) (slamAge / 0.45);
            float squash = (float) Math.sin(sp2 * Math.PI);
            matrices.scale(1f + 0.18f * squash, 1f - 0.28f * squash, 1f + 0.18f * squash);
        }

        // glisse spectrale : penche vers l'avant quand il avance + gîte + respiration
        float speed = e.limbAnimator.getSpeed(tickDelta);
        float lean = Math.min(1f, speed / 0.5f);
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(7f * lean));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 1.1) * 2.5f));
        float br = 1f + 0.015f * (float) Math.sin(t * 2.3);
        matrices.scale(br, br, br);

        // clignote quand il prend un coup
        boolean hurt = e.hurtTime > 0;
        MeshRenderer.renderRaw(matrices, consumers, hurt ? 0xF000F0 : light, WALK[0], TEX, true);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(CaptainEntity entity) { return TEX; }
}
