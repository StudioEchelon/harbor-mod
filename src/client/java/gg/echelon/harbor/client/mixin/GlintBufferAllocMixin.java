package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.render.HarborGlintRender;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.BufferAllocator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.SequencedMap;

/**
 * GLINT TEINTÉ — ordre de dessin. Le glint se teste en profondeur EQUAL : il
 * n'apparaît que sur les pixels où la géométrie de l'objet a déjà écrit sa
 * profondeur, donc il doit être dessiné APRÈS elle.
 *
 * <p>Or {@code Immediate.draw()} vide d'abord le tampon de repli (les layers
 * qu'il ne connaît pas), puis seulement les layers ayant leur propre
 * {@code BufferAllocator}. Un layer de glint teinté laissé au repli serait donc
 * dessiné avant l'objet → scintillement invisible.</p>
 *
 * <p>On lui attribue donc, à la première demande, son propre allocateur ajouté
 * en fin de séquence : il est vidé après toute la géométrie, glint vanilla
 * compris. Coût : un tampon de la taille du glint vanilla par teinte réellement
 * utilisée.</p>
 */
@Mixin(VertexConsumerProvider.Immediate.class)
public class GlintBufferAllocMixin {

    @Shadow @Final protected SequencedMap<RenderLayer, BufferAllocator> layerBuffers;

    @Inject(method = "getBuffer", at = @At("HEAD"))
    private void harbor$reserveGlintBuffer(RenderLayer layer, CallbackInfoReturnable<VertexConsumer> cir) {
        if (!(layer instanceof HarborGlintRender.Tinted)) return;
        // carte vide = fournisseur sans layers dédiés (tout part au repli, l'ordre
        // y est déjà séquentiel) ; on n'y touche pas, elle est souvent immuable.
        if (this.layerBuffers.isEmpty() || this.layerBuffers.containsKey(layer)) return;
        try {
            this.layerBuffers.put(layer, new BufferAllocator(layer.getExpectedBufferSize()));
        } catch (UnsupportedOperationException ignored) {
            // carte immuable : on laisse le layer au tampon de repli.
        }
    }
}
