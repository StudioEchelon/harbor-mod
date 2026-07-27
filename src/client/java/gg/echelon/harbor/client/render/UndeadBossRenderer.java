package gg.echelon.harbor.client.render;

import gg.echelon.harbor.entity.DrownedAdmiralEntity;
import gg.echelon.harbor.entity.UndeadBossEntity;
import gg.echelon.harbor.entity.ZombieKingEntity;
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
 * RENDU DES 3 MINI-BOSS — rigs {@link ModelPart} hiérarchiques construits à la
 * main (même approche que {@link HarborArmorRender} : pas d'OBJ, pas de layer
 * enregistrée, tout en {@code ModelPartBuilder}), animés en procédural.
 *
 * <p>Le repère est celui de vanilla après le {@code scale(-1,-1,1)} des
 * {@code LivingEntityRenderer} : Y VERS LE BAS, {@code y = 0} au niveau du cou,
 * <b>pieds à {@code y = 24}</b>. Tenir cette convention est ce qui permet au
 * {@code translate(0, -1.501, 0)} de poser le boss pile sur le sol quelle que
 * soit son échelle — un modèle dont les pieds ne sont pas à 24 s'enfonce ou
 * flotte, proportionnellement à son agrandissement.</p>
 *
 * <p>Les UV référencées ici sont le miroir EXACT du plan de découpe des
 * textures 64×64 générées pour ces trois boss (crâne en (0,0), or en bas de
 * planche, etc.) : bouger un {@code uv(...)} sans refaire la texture donne un
 * boss bariolé.</p>
 */
public class UndeadBossRenderer<T extends UndeadBossEntity> extends EntityRenderer<T> {

    public enum Kind { SKELETON_KING, ZOMBIE_KING, DROWNED_ADMIRAL }

    private final Kind kind;
    private final Identifier tex;
    private final float scale;

    private final ModelPart root, head, body, rightArm, leftArm, rightLeg, leftLeg;

    public UndeadBossRenderer(EntityRendererFactory.Context ctx, Kind kind, String texName,
                              float scale, float shadow) {
        super(ctx);
        this.kind = kind;
        this.scale = scale;
        this.shadowRadius = shadow;
        this.tex = Identifier.of("harbor", "textures/entity/" + texName + ".png");
        this.root = switch (kind) {
            case SKELETON_KING -> skeletonKing();
            case ZOMBIE_KING -> zombieKing();
            case DROWNED_ADMIRAL -> drownedAdmiral();
        };
        this.head = root.getChild("head");
        this.body = root.getChild("body");
        this.rightArm = root.getChild("right_arm");
        this.leftArm = root.getChild("left_arm");
        this.rightLeg = root.getChild("right_leg");
        this.leftLeg = root.getChild("left_leg");
    }

    @Override public Identifier getTexture(T entity) { return tex; }

    @Override
    public void render(T e, float yaw, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light) {
        super.render(e, yaw, tickDelta, matrices, consumers, light);
        matrices.push();

        float bodyYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevBodyYaw, e.bodyYaw);
        float headYaw = MathHelper.lerpAngleDegrees(tickDelta, e.prevHeadYaw, e.headYaw);
        float pitch = MathHelper.lerp(tickDelta, e.prevPitch, e.getPitch());

        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - bodyYaw));
        matrices.scale(-scale, -scale, scale);
        matrices.translate(0f, -1.501f, 0f);

        animate(e, tickDelta, MathHelper.wrapDegrees(headYaw - bodyYaw), pitch);

        VertexConsumer buf = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(tex));
        root.render(matrices, buf, light, OverlayTexture.getUv(0f, e.hurtTime > 0));
        matrices.pop();
    }

    // ── animation procédurale ─────────────────────────────────────────

    private void animate(T e, float tickDelta, float headYawDelta, float pitch) {
        float limbPos = e.limbAnimator.getPos(tickDelta);
        float limbSpeed = Math.min(e.limbAnimator.getSpeed(tickDelta), 1f);
        float age = e.age + tickDelta;

        head.yaw = headYawDelta * (float) (Math.PI / 180.0);
        head.pitch = pitch * (float) (Math.PI / 180.0);
        body.pitch = 0f;
        body.yaw = 0f;

        // marche : jambes/bras en opposition, amplitude selon la vitesse réelle
        float swing = MathHelper.cos(limbPos * 0.6662f) * 1.35f * limbSpeed;
        rightLeg.pitch = swing;
        leftLeg.pitch = -swing;
        rightArm.pitch = -swing * 0.75f;
        leftArm.pitch = swing * 0.75f;
        rightArm.roll = 0f;
        leftArm.roll = 0f;

        // respiration / balancement d'inertie (les colosses ne sont jamais figés)
        float idle = MathHelper.sin(age * 0.045f) * 0.05f;
        rightArm.roll += idle;
        leftArm.roll -= idle;

        // coup de mêlée : le bras droit s'abat
        float swingProg = e.getHandSwingProgress(tickDelta);
        if (swingProg > 0f) {
            float f = MathHelper.sin(swingProg * (float) Math.PI);
            rightArm.pitch -= f * 1.9f;
            body.yaw = f * 0.25f;
        }

        switch (kind) {
            case ZOMBIE_KING -> {
                // télégraphe de la frappe au sol : les DEUX bras montent à la verticale
                if (e instanceof ZombieKingEntity zk && zk.isWindingUp()) {
                    rightArm.pitch = -2.6f;
                    leftArm.pitch = -2.6f;
                    rightArm.roll = -0.25f;
                    leftArm.roll = 0.25f;
                    body.pitch = -0.15f;
                } else {
                    // bras de zombie tendus en avant, jamais tout à fait droits
                    rightArm.pitch -= 1.35f;
                    leftArm.pitch -= 1.35f;
                    rightArm.roll -= 0.10f;
                    leftArm.roll += 0.10f;
                }
            }
            case DROWNED_ADMIRAL -> {
                // charge sous-marine : il se met à l'horizontale, trident en avant
                if (e instanceof DrownedAdmiralEntity ad && ad.isCharging()) {
                    body.pitch = -0.95f;
                    head.pitch += 0.6f;
                    rightArm.pitch = -2.9f;
                    leftArm.pitch = -0.4f;
                    rightLeg.pitch = 0.25f;
                    leftLeg.pitch = -0.25f;
                } else {
                    rightArm.pitch -= 0.25f;   // trident tenu bas, prêt
                }
            }
            case SKELETON_KING -> {
                // lame massive maintenue en garde haute quand il ne frappe pas
                if (swingProg <= 0f) rightArm.pitch -= 0.55f;
            }
        }
    }

    // ════════════════════════════════════════════════════════════════
    //  RIGS — pieds à y=24, cou à y=0 (voir javadoc de classe)
    // ════════════════════════════════════════════════════════════════

    /** ROI SQUELETTE : couronne à pointes, cape, lame massive. */
    private static ModelPart skeletonKing() {
        ModelData data = new ModelData();
        ModelPartData root = data.getRoot();

        ModelPartData head = root.addChild("head", ModelPartBuilder.create()
                .uv(0, 0).cuboid(-4f, -8f, -4f, 8, 8, 8), ModelTransform.NONE);
        // couronne : 4 segments d'anneau + 4 pointes (uv or, bas de planche)
        head.addChild("crown_f", ModelPartBuilder.create().uv(0, 52)
                .cuboid(-5f, -10.5f, -5f, 10, 2, 2), ModelTransform.NONE);
        head.addChild("crown_b", ModelPartBuilder.create().uv(0, 52)
                .cuboid(-5f, -10.5f, 3f, 10, 2, 2), ModelTransform.NONE);
        head.addChild("crown_l", ModelPartBuilder.create().uv(0, 52)
                .cuboid(-5f, -10.5f, -3f, 2, 2, 6), ModelTransform.NONE);
        head.addChild("crown_r", ModelPartBuilder.create().uv(0, 52)
                .cuboid(3f, -10.5f, -3f, 2, 2, 6), ModelTransform.NONE);
        for (int i = 0; i < 4; i++) {
            float sx = (i % 2 == 0) ? -4.5f : 2.5f;
            float sz = (i < 2) ? -4.5f : 2.5f;
            head.addChild("spike" + i, ModelPartBuilder.create().uv(24, 52)
                    .cuboid(sx, -14f, sz, 2, 4, 2), ModelTransform.NONE);
        }

        ModelPartData body = root.addChild("body", ModelPartBuilder.create()
                .uv(32, 0).cuboid(-5f, 0f, -3f, 10, 14, 6), ModelTransform.NONE);
        body.addChild("cape", ModelPartBuilder.create()
                .uv(0, 34).cuboid(-5f, 0f, 0f, 10, 16, 1), ModelTransform.of(0f, 0.5f, 3f, 0.14f, 0f, 0f));

        ModelPartData rArm = root.addChild("right_arm", ModelPartBuilder.create()
                .uv(0, 16).cuboid(-3f, -1f, -2f, 4, 14, 4), ModelTransform.pivot(-6.5f, 1f, 0f));
        root.addChild("left_arm", ModelPartBuilder.create()
                .uv(16, 16).cuboid(-1f, -1f, -2f, 4, 14, 4), ModelTransform.pivot(6.5f, 1f, 0f));

        // LA LAME : conteneur pivoté à la main droite, poignée → garde → lame
        ModelPartData sword = rArm.addChild("sword", ModelPartBuilder.create(),
                ModelTransform.of(-1f, 12f, -1f, -1.05f, 0f, 0f));
        sword.addChild("grip", ModelPartBuilder.create()
                .uv(52, 38).cuboid(-1f, -1f, -1f, 2, 5, 2), ModelTransform.NONE);
        sword.addChild("guard", ModelPartBuilder.create()
                .uv(32, 38).cuboid(-4f, 4f, -1f, 8, 2, 2), ModelTransform.NONE);
        sword.addChild("blade", ModelPartBuilder.create()
                .uv(22, 34).cuboid(-1f, 6f, -1f, 2, 16, 2), ModelTransform.NONE);

        root.addChild("right_leg", ModelPartBuilder.create()
                .uv(32, 20).cuboid(-2f, 0f, -2f, 4, 10, 4), ModelTransform.pivot(-2.5f, 14f, 0f));
        root.addChild("left_leg", ModelPartBuilder.create()
                .uv(48, 20).cuboid(-2f, 0f, -2f, 4, 10, 4), ModelTransform.pivot(2.5f, 14f, 0f));

        return TexturedModelData.of(data, 64, 64).createModel();
    }

    /** ROI ZOMBIE : tête et bras surdimensionnés, jambes courtes, couronne bosselée. */
    private static ModelPart zombieKing() {
        ModelData data = new ModelData();
        ModelPartData root = data.getRoot();

        ModelPartData head = root.addChild("head", ModelPartBuilder.create()
                .uv(0, 0).cuboid(-5f, -10f, -5f, 10, 10, 10), ModelTransform.NONE);
        head.addChild("crown_f", ModelPartBuilder.create().uv(24, 42)
                .cuboid(-6f, -12.5f, -6f, 12, 2, 2), ModelTransform.NONE);
        head.addChild("crown_b", ModelPartBuilder.create().uv(24, 42)
                .cuboid(-6f, -12.5f, 4f, 12, 2, 2), ModelTransform.NONE);
        head.addChild("crown_l", ModelPartBuilder.create().uv(24, 42)
                .cuboid(-6f, -12.5f, -4f, 2, 2, 8), ModelTransform.NONE);
        head.addChild("crown_r", ModelPartBuilder.create().uv(24, 42)
                .cuboid(4f, -12.5f, -4f, 2, 2, 8), ModelTransform.NONE);

        root.addChild("body", ModelPartBuilder.create()
                .uv(0, 20).cuboid(-6f, 0f, -4f, 12, 14, 8), ModelTransform.NONE);

        root.addChild("right_arm", ModelPartBuilder.create()
                .uv(40, 0).cuboid(-4f, -2f, -3f, 6, 16, 6), ModelTransform.pivot(-8.5f, 2f, 0f));
        root.addChild("left_arm", ModelPartBuilder.create()
                .uv(40, 22).cuboid(-2f, -2f, -3f, 6, 16, 6), ModelTransform.pivot(8.5f, 2f, 0f));

        root.addChild("right_leg", ModelPartBuilder.create()
                .uv(0, 42).cuboid(-3f, 0f, -3f, 6, 10, 6), ModelTransform.pivot(-3.5f, 14f, 0f));
        root.addChild("left_leg", ModelPartBuilder.create()
                .uv(24, 46).cuboid(-3f, 0f, -3f, 6, 10, 6), ModelTransform.pivot(3.5f, 14f, 0f));

        return TexturedModelData.of(data, 64, 64).createModel();
    }

    /** AMIRAL NOYÉ : bicorne à large bord, habit à boutons, trident à trois dents. */
    private static ModelPart drownedAdmiral() {
        ModelData data = new ModelData();
        ModelPartData root = data.getRoot();

        ModelPartData head = root.addChild("head", ModelPartBuilder.create()
                .uv(0, 0).cuboid(-4f, -8f, -4f, 8, 8, 8), ModelTransform.NONE);
        head.addChild("hat_brim", ModelPartBuilder.create()
                .uv(0, 16).cuboid(-6f, -9.5f, -6f, 12, 1, 12), ModelTransform.NONE);
        head.addChild("hat_crown", ModelPartBuilder.create()
                .uv(0, 29).cuboid(-3.5f, -13f, -3.5f, 7, 4, 7), ModelTransform.NONE);

        root.addChild("body", ModelPartBuilder.create()
                .uv(32, 0).cuboid(-4f, 0f, -2f, 8, 12, 4), ModelTransform.NONE);

        ModelPartData rArm = root.addChild("right_arm", ModelPartBuilder.create()
                .uv(28, 29).cuboid(-3f, -2f, -2f, 4, 12, 4), ModelTransform.pivot(-5f, 2f, 0f));
        root.addChild("left_arm", ModelPartBuilder.create()
                .uv(44, 29).cuboid(-1f, -2f, -2f, 4, 12, 4), ModelTransform.pivot(5f, 2f, 0f));

        // LE TRIDENT : hampe + tête + 3 dents, conteneur incliné dans la main
        ModelPartData spear = rArm.addChild("trident", ModelPartBuilder.create(),
                ModelTransform.of(-1f, 9f, -1f, -1.25f, 0f, 0f));
        spear.addChild("shaft", ModelPartBuilder.create()
                .uv(56, 0).cuboid(-0.5f, -9f, -0.5f, 1, 18, 1), ModelTransform.NONE);
        spear.addChild("tip", ModelPartBuilder.create()
                .uv(48, 19).cuboid(-2.5f, -10f, -0.5f, 5, 1, 1), ModelTransform.NONE);
        for (int i = 0; i < 3; i++) {
            spear.addChild("prong" + i, ModelPartBuilder.create()
                    .uv(48, 21).cuboid(-2.5f + i * 2f, -14f, -0.5f, 1, 4, 1), ModelTransform.NONE);
        }

        root.addChild("right_leg", ModelPartBuilder.create()
                .uv(0, 40).cuboid(-2f, 0f, -2f, 4, 12, 4), ModelTransform.pivot(-2f, 12f, 0f));
        root.addChild("left_leg", ModelPartBuilder.create()
                .uv(16, 40).cuboid(-2f, 0f, -2f, 4, 12, 4), ModelTransform.pivot(2f, 12f, 0f));

        return TexturedModelData.of(data, 64, 64).createModel();
    }
}
