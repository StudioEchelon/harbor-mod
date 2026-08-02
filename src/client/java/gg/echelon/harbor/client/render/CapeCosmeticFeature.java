package gg.echelon.harbor.client.render;

import gg.echelon.harbor.client.ClientCosmetics;
import gg.echelon.harbor.game.Cosmetics;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * CAPES cosmétiques du JOUEUR rendues avec le VRAI système de cape de Minecraft.
 *
 * <p>C'est une réplique fidèle de {@code net.minecraft.client.render.entity.feature.CapeFeatureRenderer} :
 * <ul>
 *   <li>Même géométrie : on appelle {@link PlayerEntityModel#renderCape} qui dessine le
 *       ModelPart cape vanilla (plan 10×16, épaisseur 1). La RÉSOLUTION affichée dépend
 *       uniquement du fichier PNG lié (l'UV normalisée [0,1] s'adapte automatiquement à la
 *       taille réelle du fichier) — une texture 512×256 au lieu de 64×32 donne un visage
 *       80×128px au lieu de 10×16px, SANS toucher au ModelPart ni à son UV. Le contenu doit
 *       être placé à l'offset proportionnel (8,8) dans le fichier HD, pas (0,0) : vanilla
 *       réserve 1px (donc 8px à l'échelle HD ×8) tout autour pour les faces latérales du plan.</li>
 *   <li>Même physique de balancement : on lit les champs interpolés {@code capeX/Y/Z} du joueur
 *       (mis à jour chaque tick par Minecraft indépendamment de la présence d'une cape) et on
 *       recalcule les angles exactement comme le vanilla (poussée selon le déplacement, clamps,
 *       bob de marche via {@code strideDistance}/{@code horizontalSpeed}, +25° accroupi).</li>
 *   <li>Même ancrage : translate +0.125 en Z (dos), rotations X/Z/Y identiques.</li>
 * </ul>
 *
 * <p>Enregistré comme {@link FeatureRenderer} sur le {@link PlayerEntityRenderer} : dessine APRÈS
 * l'armure et l'élytre → la cape passe PAR-DESSUS, comme la cape vanilla. Ne s'active QUE si le
 * joueur a une cape cosmétique équipée (via {@link ClientCosmetics}), avec sa texture custom.
 */
public class CapeCosmeticFeature extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {

    public CapeCosmeticFeature(FeatureRendererContext<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> ctx) {
        super(ctx);
    }

    @Override
    public void render(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                       AbstractClientPlayerEntity player, float limbAngle, float limbDistance, float tickDelta,
                       float age, float headYaw, float headPitch) {
        if (player.isInvisible()) return;

        // cape cosmétique équipée ? sinon rien (on n'écrase pas la cape vanilla du joueur)
        Cosmetics.Cosmetic cape = ClientCosmetics.equipped(player.getUuid(), Cosmetics.Slot.CAPE);
        if (cape == null || cape.texture() == null) return;
        Identifier tex = Identifier.tryParse(cape.texture());
        if (tex == null) return;

        matrices.push();
        // ancrage sur le dos (identique CapeFeatureRenderer)
        matrices.translate(0.0F, 0.0F, 0.125F);

        // ── déplacement interpolé du joueur → alimente le balancement de la cape ──
        double d = MathHelper.lerp((double) tickDelta, player.prevCapeX, player.capeX)
                - MathHelper.lerp((double) tickDelta, player.prevX, player.getX());
        double e = MathHelper.lerp((double) tickDelta, player.prevCapeY, player.capeY)
                - MathHelper.lerp((double) tickDelta, player.prevY, player.getY());
        double f = MathHelper.lerp((double) tickDelta, player.prevCapeZ, player.capeZ)
                - MathHelper.lerp((double) tickDelta, player.prevZ, player.getZ());

        float bodyYaw = player.prevBodyYaw + (player.bodyYaw - player.prevBodyYaw) * tickDelta;
        double sin = MathHelper.sin(bodyYaw * (float) (Math.PI / 180.0));
        double cos = -MathHelper.cos(bodyYaw * (float) (Math.PI / 180.0));

        // angle vertical (retombée / flottement selon la vitesse verticale)
        float pitch = (float) e * 10.0F;
        pitch = MathHelper.clamp(pitch, -6.0F, 32.0F);
        // poussée arrière de la cape selon la vitesse horizontale dans l'axe du corps
        float lift = (float) (d * sin + f * cos) * 100.0F;
        lift = MathHelper.clamp(lift, 0.0F, 150.0F);
        // torsion latérale
        float roll = (float) (d * cos - f * sin) * 100.0F;
        roll = MathHelper.clamp(roll, -20.0F, 20.0F);
        if (lift < 0.0F) lift = 0.0F;

        // bob de marche : ondulation synchronisée avec la foulée
        float stride = MathHelper.lerp(tickDelta, player.prevStrideDistance, player.strideDistance);
        pitch += MathHelper.sin(MathHelper.lerp(tickDelta, player.prevHorizontalSpeed, player.horizontalSpeed) * 6.0F) * 32.0F * stride;
        // accroupi : la cape se relève
        if (player.isInSneakingPose()) {
            pitch += 25.0F;
        }

        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(6.0F + lift / 2.0F + pitch));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(roll / 2.0F));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180.0F - roll / 2.0F));

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntitySolid(tex));
        getContextModel().renderCape(matrices, vc, light, OverlayTexture.DEFAULT_UV);
        matrices.pop();
    }
}
