package gg.echelon.harbor.client;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.HarborArrowEntity;
import gg.echelon.harbor.game.HarborArrows;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.ProjectileEntityRenderer;
import net.minecraft.util.Identifier;

/**
 * Côté client des 15 flèches Harbor : UN seul renderer pour UN seul type
 * d'entité — la texture est choisie par le {@code Kind} porté en donnée suivie.
 * Rien d'autre à brancher : géométrie, rotation et plantage sont ceux de la
 * flèche vanilla ({@link ProjectileEntityRenderer}).
 */
public final class HarborArrowsClient {

    private HarborArrowsClient() {}

    /** une texture 32×32 par munition, au gabarit vanilla de la flèche. */
    private static final Identifier[] TEXTURES;
    static {
        HarborArrowEntity.Kind[] kinds = HarborArrowEntity.Kind.values();
        TEXTURES = new Identifier[kinds.length];
        for (int i = 0; i < kinds.length; i++) {
            TEXTURES[i] = Identifier.of(Harbor.MOD_ID,
                    "textures/entity/harbor_arrow/" + HarborArrows.idOf(kinds[i]) + ".png");
        }
    }

    public static void init() {
        EntityRendererRegistry.register(HarborArrows.ARROW_ENTITY, HarborArrowRenderer::new);
    }

    private static final class HarborArrowRenderer extends ProjectileEntityRenderer<HarborArrowEntity> {

        HarborArrowRenderer(EntityRendererFactory.Context ctx) { super(ctx); }

        @Override
        public Identifier getTexture(HarborArrowEntity entity) {
            int i = entity.kind().ordinal();
            return TEXTURES[i >= 0 && i < TEXTURES.length ? i : 0];
        }
    }
}
