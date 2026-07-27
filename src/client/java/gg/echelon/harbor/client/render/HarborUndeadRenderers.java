package gg.echelon.harbor.client.render;

import gg.echelon.harbor.HarborUndead;
import gg.echelon.harbor.entity.ReefWitchEntity;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.entity.DrownedEntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.FlyingItemEntityRenderer;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.SkeletonEntityRenderer;
import net.minecraft.client.render.entity.ZombieEntityRenderer;
import net.minecraft.client.render.entity.feature.HeldItemFeatureRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.entity.mob.AbstractSkeletonEntity;
import net.minecraft.entity.mob.DrownedEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.ZombieEntity;
import net.minecraft.util.Identifier;

/**
 * ENREGISTREMENT CLIENT du pack morts-vivants — un seul point d'entrée
 * ({@link #init()}) appelé par une ligne de {@code HarborClient}.
 *
 * <p>Choix de rendu : les 6 mobs bipèdes réutilisent les renderers VANILLA
 * (noyé / squelette / zombie) avec une simple peau Harbor — c'est le même
 * pattern que {@code SEA_ARCHER} et {@code SEA_CREEPER}, et ça évite six
 * modèles maison pour un résultat identique. Seuls les 3 mini-boss ont un rig
 * dédié ({@link UndeadBossRenderer}), là où la silhouette est un vrai enjeu.</p>
 */
public final class HarborUndeadRenderers {

    private HarborUndeadRenderers() {}

    private static Identifier tex(String name) {
        return Identifier.of("harbor", "textures/entity/" + name + ".png");
    }

    public static void init() {
        // ── noyé corsaire : modèle noyé vanilla, peau teal + bandana ──
        EntityRendererRegistry.register(HarborUndead.CORSAIR_DROWNED,
                ctx -> new DrownedEntityRenderer(ctx) {
                    private final Identifier TEX = tex("corsair_drowned");
                    @Override public Identifier getTexture(DrownedEntity e) { return TEX; }
                });

        // ── squelettes (équipage / canonnier / allié) ────────────────
        EntityRendererRegistry.register(HarborUndead.CREW_SKELETON,
                ctx -> new SkeletonEntityRenderer(ctx) {
                    private final Identifier TEX = tex("crew_skeleton");
                    @Override public Identifier getTexture(AbstractSkeletonEntity e) { return TEX; }
                });
        EntityRendererRegistry.register(HarborUndead.CANNONEER_SKELETON,
                ctx -> new SkeletonEntityRenderer(ctx) {
                    private final Identifier TEX = tex("cannoneer_skeleton");
                    @Override public Identifier getTexture(AbstractSkeletonEntity e) { return TEX; }
                });
        EntityRendererRegistry.register(HarborUndead.ALLIED_SKELETON,
                ctx -> new SkeletonEntityRenderer(ctx) {
                    private final Identifier TEX = tex("allied_skeleton");
                    @Override public Identifier getTexture(AbstractSkeletonEntity e) { return TEX; }
                });

        // ── marcheur de glace : modèle zombie, peau givrée ────────────
        EntityRendererRegistry.register(HarborUndead.ICE_WALKER,
                ctx -> new ZombieEntityRenderer(ctx) {
                    private final Identifier TEX = tex("ice_walker");
                    @Override public Identifier getTexture(ZombieEntity e) { return TEX; }
                });

        // ── sorcière des récifs : pas un mob vanilla, rig bipède générique ──
        EntityRendererRegistry.register(HarborUndead.REEF_WITCH,
                ctx -> new BipedSkinRenderer<ReefWitchEntity>(ctx, "reef_witch", 0.5f));

        // ── boulet du canonnier : rendu item en vol ───────────────────
        EntityRendererRegistry.register(HarborUndead.UNDEAD_CANNONBALL,
                ctx -> new FlyingItemEntityRenderer<>(ctx));

        // ── les 3 mini-boss : rigs ModelPart dédiés ───────────────────
        EntityRendererRegistry.register(HarborUndead.SKELETON_KING,
                ctx -> new UndeadBossRenderer<>(ctx, UndeadBossRenderer.Kind.SKELETON_KING,
                        "skeleton_king", 1.45f, 0.9f));
        EntityRendererRegistry.register(HarborUndead.ZOMBIE_KING,
                ctx -> new UndeadBossRenderer<>(ctx, UndeadBossRenderer.Kind.ZOMBIE_KING,
                        "zombie_king", 1.55f, 1.2f));
        EntityRendererRegistry.register(HarborUndead.DROWNED_ADMIRAL,
                ctx -> new UndeadBossRenderer<>(ctx, UndeadBossRenderer.Kind.DROWNED_ADMIRAL,
                        "drowned_admiral", 1.25f, 0.8f));
    }

    /**
     * Rendu bipède générique sur le rig ZOMBIE vanilla (head/hat/body/bras/jambes)
     * + item en main. Pour les mobs Harbor qui ne descendent d'aucun mob vanilla
     * et n'ont donc pas de renderer réutilisable.
     */
    public static class BipedSkinRenderer<T extends MobEntity>
            extends MobEntityRenderer<T, BipedEntityModel<T>> {

        private final Identifier tex;

        public BipedSkinRenderer(EntityRendererFactory.Context ctx, String texName, float shadow) {
            super(ctx, new BipedEntityModel<>(ctx.getPart(EntityModelLayers.ZOMBIE)), shadow);
            this.tex = tex(texName);
            addFeature(new HeldItemFeatureRenderer<>(this, ctx.getHeldItemRenderer()));
        }

        @Override public Identifier getTexture(T entity) { return tex; }
    }
}
