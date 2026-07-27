package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.CrowEntity;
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
 * CORBEAU — modèle 3D fait main (cuboïdes texturés, atlas 64×64 généré) :
 * corps + tête + bec + queue + deux ailes + deux pattes.
 *
 * <p>Les uv sont SYNCHRONES avec {@code scratch_texgen_agri/AgriTexGen.java} :
 * corps uv(0,0) 4×4×6 · tête uv(24,0) 3×3×3 · bec uv(40,0) 1×1×3 ·
 * queue uv(0,12) 3×1×5 · aile G uv(20,12) et aile D uv(20,18) 5×1×4 ·
 * pattes uv(0,20) et uv(6,20) 1×3×1.</p>
 *
 * <p>Animation : battement d'ailes sinusoïdal indexé sur la vitesse ; en vol
 * les ailes sont grandes ouvertes, POSÉ elles se replient le long du corps et
 * la tête picore.</p>
 */
public class CrowRenderer extends EntityRenderer<CrowEntity> {

    private static final Identifier TEXTURE = Identifier.of("harbor", "textures/entity/crow.png");

    private final ModelPart root;
    private final ModelPart body, head, wingLeft, wingRight;

    public CrowRenderer(EntityRendererFactory.Context ctx) {
        super(ctx);
        this.shadowRadius = 0.22f;
        this.root = buildModel();
        this.body = root.getChild("body");
        this.head = root.getChild("head");
        this.wingLeft = root.getChild("wing_left");
        this.wingRight = root.getChild("wing_right");
    }

    /** géométrie : y=0 au niveau des pattes, l'oiseau regarde vers -Z. */
    private static ModelPart buildModel() {
        ModelData data = new ModelData();
        ModelPartData r = data.getRoot();

        r.addChild("body", ModelPartBuilder.create()
                .uv(0, 0).cuboid(-2f, -5f, -3f, 4f, 4f, 6f), ModelTransform.NONE);
        r.addChild("head", ModelPartBuilder.create()
                .uv(24, 0).cuboid(-1.5f, -3f, -3f, 3f, 3f, 3f)
                .uv(40, 0).cuboid(-0.5f, -1.5f, -6f, 1f, 1f, 3f),
                ModelTransform.pivot(0f, -5f, -1.5f));
        r.addChild("tail", ModelPartBuilder.create()
                .uv(0, 12).cuboid(-1.5f, -0.5f, 0f, 3f, 1f, 5f),
                ModelTransform.pivot(0f, -3f, 3f));
        r.addChild("wing_left", ModelPartBuilder.create()
                .uv(20, 12).cuboid(0f, -0.5f, -2f, 5f, 1f, 4f),
                ModelTransform.pivot(2f, -4.5f, -0.5f));
        r.addChild("wing_right", ModelPartBuilder.create()
                .uv(20, 18).cuboid(-5f, -0.5f, -2f, 5f, 1f, 4f),
                ModelTransform.pivot(-2f, -4.5f, -0.5f));
        r.addChild("leg_left", ModelPartBuilder.create()
                .uv(0, 20).cuboid(-0.5f, 0f, -0.5f, 1f, 3f, 1f),
                ModelTransform.pivot(1f, -1f, 0f));
        r.addChild("leg_right", ModelPartBuilder.create()
                .uv(6, 20).cuboid(-0.5f, 0f, -0.5f, 1f, 3f, 1f),
                ModelTransform.pivot(-1f, -1f, 0f));

        return TexturedModelData.of(data, 64, 64).createModel();
    }

    @Override
    public void render(CrowEntity e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());
        boolean perched = e.isPerched();

        // rythme du battement : lent au planer, rapide à l'approche
        float speed = (float) e.getVelocity().length();
        float t = e.age + tickDelta;
        float flap = perched ? 0f
                : MathHelper.sin(t * (0.35f + speed * 1.6f)) * (0.55f + speed * 1.1f);
        float fold = perched ? 1.35f : 0f;   // ailes repliées le long du corps

        wingLeft.roll = -flap - fold;
        wingRight.roll = flap + fold;
        wingLeft.yaw = perched ? -0.25f : 0f;
        wingRight.yaw = perched ? 0.25f : 0f;

        // picorage : la tête pique vers le bas par à-coups
        head.pitch = perched ? Math.max(0f, MathHelper.sin(t * 0.55f)) * 1.1f : pitch * 0.012f;
        body.pitch = perched ? 0.25f : 0f;

        matrices.push();
        matrices.translate(0f, 0.20f, 0f);          // y modèle 0 ≈ pattes au sol
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - bodyYaw));
        if (!perched) {
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-pitch * 0.45f));
        }
        matrices.scale(-1f, -1f, 1f);

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEXTURE));
        root.render(matrices, vc, light, OverlayTexture.DEFAULT_UV);
        matrices.pop();
    }

    @Override
    public Identifier getTexture(CrowEntity entity) { return TEXTURE; }
}
