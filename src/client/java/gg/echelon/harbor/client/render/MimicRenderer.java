package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.MimicEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * MIMIC — même baril texturé que le débris (c'est le principe du piège), plus
 * la gueule. L'ouverture est pilotée par le tracker serveur ({@code OPEN}) : le
 * couvercle bascule, les dents sortent, les yeux s'allument. Le corps tangue
 * sur la houle comme un débris tant qu'il n'a pas de proie, puis se met à
 * mastiquer quand il en traque une.
 */
public class MimicRenderer extends EntityRenderer<MimicEntity> {

    public MimicRenderer(EntityRendererFactory.Context ctx) { super(ctx); }

    @Override
    public void render(MimicEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();

        double t = System.nanoTime() / 1e9 + e.getId() * 0.7;
        boolean hunting = e.getTarget() != null;

        // tangage de flottaison — identique au débris tant qu'il fait le mort
        matrices.translate(0, 0.05 + 0.06 * Math.sin(t * 1.6), 0);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - yaw));
        float sway = hunting ? 3f : 5f;
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees((float) Math.sin(t * 1.2) * sway));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(t * 1.5 + 1) * sway));

        // bond de nage : il « saute » vers sa proie plutôt que de glisser
        if (hunting) matrices.translate(0, 0.05 * Math.abs(Math.sin(t * 6.0)), 0);

        float open = MathHelper.clamp(e.openFraction(), 0f, 1f);
        float chomp = hunting ? (float) (0.5 + 0.5 * Math.sin(t * 9.0)) : 0.2f;
        DriftProps.mimic(matrices, DriftProps.buffer(consumers), light, open, chomp);

        matrices.pop();
    }

    @Override
    public Identifier getTexture(MimicEntity entity) { return DriftProps.TEX; }
}
