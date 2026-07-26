package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.HarborChestBlock;
import gg.echelon.harbor.block.HarborChestBlockEntity;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactory;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * COFFRES-MINERAIS — rendu du VRAI modèle de coffre Minecraft (base 14×10×14
 * + couvercle 14×5×14 + loquet) texturé avec la matière du minerai.
 *
 * On réutilise le ModelPart du coffre vanilla (EntityModelLayers.CHEST) fourni
 * par le contexte : ses enfants "bottom" (base), "lid" (couvercle) et "lock"
 * (loquet) sont exactement la géométrie du coffre single. Seule la TEXTURE
 * change : un atlas 64×64 par minerai (textures/entity/chest/ore/<gem>.png)
 * rempli du motif du bloc de stockage.
 *
 * Le couvercle s'ouvre/se ferme via {@link HarborChestBlockEntity#getAnimationProgress}
 * (piloté par le ViewerCountManager du BlockEntity, comme un coffre vanilla).
 */
public class OreChestRenderer implements BlockEntityRenderer<HarborChestBlockEntity> {

    private final ModelPart base;
    private final ModelPart lid;
    private final ModelPart latch;

    /** cache des identifiants de texture par minerai (zéro alloc par frame). */
    private static final Map<String, Identifier> TEX = new HashMap<>();

    public OreChestRenderer(BlockEntityRendererFactory.Context ctx) {
        ModelPart root = ctx.getLayerModelPart(EntityModelLayers.CHEST);
        this.base = root.getChild("bottom");
        this.lid = root.getChild("lid");
        this.latch = root.getChild("lock");
    }

    private static Identifier tex(String oreId) {
        return TEX.computeIfAbsent(oreId,
                id -> Identifier.of("harbor", "textures/entity/chest/ore/" + id + ".png"));
    }

    @Override
    public void render(HarborChestBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        if (!(be.getCachedState().getBlock() instanceof HarborChestBlock chest) || !chest.isOreChest()) {
            return; // seuls les coffres-minerais sont rendus ici
        }

        matrices.push();
        // même repère que le ChestBlockEntityRenderer vanilla : le modèle coffre
        // est authored en espace bloc (Y vers le haut), donc pas de flip.
        // Le bloc-minerai n'a pas de propriété FACING → orientation par défaut.
        matrices.translate(0.5f, 0.5f, 0.5f);
        matrices.translate(-0.5f, -0.5f, -0.5f);

        // ouverture du couvercle : 0 fermé → 1 ouvert (courbe vanilla)
        float progress = be.getAnimationProgress(tickDelta);
        progress = 1.0f - progress;
        progress = 1.0f - progress * progress * progress;
        float pitch = -(progress * ((float) Math.PI / 2f));
        lid.pitch = pitch;
        latch.pitch = pitch;

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutout(tex(chest.oreId)));
        lid.render(matrices, vc, light, overlay);
        latch.render(matrices, vc, light, overlay);
        base.render(matrices, vc, light, overlay);

        matrices.pop();
    }
}
