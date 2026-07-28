package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.render.HarborGlintRender;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.ArmorFeatureRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GLINT TEINTÉ — armure PORTÉE. L'armure ne passe pas par
 * {@code ItemRenderer.renderItem} (elle est peinte sur le modèle de l'entité),
 * elle a donc son propre point de publication de la teinte.
 *
 * <p>{@code renderArmor} est appelée une fois par emplacement d'équipement et
 * finit par demander {@code RenderLayer.getArmorEntityGlint()} — que
 * {@code GlintLayerMixin} substitue.</p>
 */
@Mixin(ArmorFeatureRenderer.class)
public class GlintArmorFeatureMixin {

    @Inject(method = "renderArmor", at = @At("HEAD"))
    private void harbor$glintPush(MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                  LivingEntity entity, EquipmentSlot slot, int light,
                                  BipedEntityModel<?> model, CallbackInfo ci) {
        HarborGlintRender.push(entity.getEquippedStack(slot));
    }

    @Inject(method = "renderArmor", at = @At("RETURN"))
    private void harbor$glintPop(MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                 LivingEntity entity, EquipmentSlot slot, int light,
                                 BipedEntityModel<?> model, CallbackInfo ci) {
        HarborGlintRender.pop();
    }
}
