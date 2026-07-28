package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.render.HarborGlintRender;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GLINT TEINTÉ — publie la teinte de l'objet pendant son rendu.
 *
 * <p>C'est le point de passage unique du rendu d'objet : inventaire et GUI
 * ({@code DrawContext.drawItem}), objet en main (1re et 3e personne), objet au
 * sol ({@code ItemEntityRenderer}), cadres, présentoirs. Tout ce qui suit —
 * y compris les modèles builtin — se produit entre le {@code HEAD} et le
 * {@code RETURN}, donc {@code GlintLayerMixin} y voit la bonne teinte.</p>
 */
@Mixin(ItemRenderer.class)
public class GlintItemRendererMixin {

    @Inject(method = "renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/render/model/json/ModelTransformationMode;ZLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;IILnet/minecraft/client/render/model/BakedModel;)V",
            at = @At("HEAD"))
    private void harbor$glintPush(ItemStack stack, ModelTransformationMode mode, boolean leftHanded,
                                  MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                  int light, int overlay, BakedModel model, CallbackInfo ci) {
        HarborGlintRender.push(stack);
    }

    @Inject(method = "renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/render/model/json/ModelTransformationMode;ZLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;IILnet/minecraft/client/render/model/BakedModel;)V",
            at = @At("RETURN"))
    private void harbor$glintPop(ItemStack stack, ModelTransformationMode mode, boolean leftHanded,
                                 MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                 int light, int overlay, BakedModel model, CallbackInfo ci) {
        HarborGlintRender.pop();
    }
}
