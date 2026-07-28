package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.DrillBlockEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * FOREUSE — le bâti et le carter sont un modèle JSON classique ; ce BER dessine
 * la seule pièce MOBILE : la TÊTE DE FORAGE conique qui descend au travers du
 * socle et tourne sur elle-même.
 *
 * Angle pris sur l'HORLOGE RÉELLE ({@link Util#getMeasuringTimeMs()}) comme le
 * phare : rotation fluide même quand le temps du monde est figé, et zéro
 * dépendance à un compteur synchronisé.
 */
public class DrillRenderer implements BlockEntityRenderer<DrillBlockEntity> {

    private static final Identifier TEX_BIT =
            Identifier.of("harbor", "textures/block/drill_bit.png");
    private static final Identifier TEX_SIDE =
            Identifier.of("harbor", "textures/block/drill_side.png");

    /** tours par seconde de la tête quand la machine fore. */
    private static final float RPS = 1.6f;

    @Override public boolean rendersOutsideBoundingBox(DrillBlockEntity be) { return true; }
    @Override public int getRenderDistance() { return 64; }

    @Override
    public void render(DrillBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        boolean on = be.working();
        long ms = Util.getMeasuringTimeMs() % 3_600_000L;
        float spin = on ? (ms * 0.001f * RPS * 360f) % 360f : 0f;
        // léger va-et-vient vertical pendant le forage (la tête « mord »)
        float bob = on ? MathHelper.sin(ms * 0.006f) * 0.035f : 0f;

        // ⚠️ NE JAMAIS tenir deux VertexConsumer à la fois sur un provider
        // Immediate : demander un second layer FERME le tampon du premier
        // (Immediate.getBuffer vide le layer courant quand on en demande un autre).
        // Écrire ensuite dans la référence périmée lève « Not building! » et fait
        // planter le rendu — c'est exactement ce qui est arrivé ici. On demande
        // donc chaque tampon JUSTE AVANT de s'en servir, et on ne revient jamais
        // à un layer déjà quitté.

        // ── mandrin fixe, dans le carter (acier) ──────────────────────────
        VertexConsumer steel = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_SIDE));
        MachineParts.cylinder(matrices, steel, 0.5f, 0.5f, 0.30f, 0.52f, 0.15f, 8,
                255, 255, 255, 255, light, overlay);

        // ── à partir d'ici tout est en texture de tête de forage ──────────
        VertexConsumer bit = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX_BIT));

        matrices.push();
        matrices.translate(0.5f, bob, 0.5f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));
        matrices.translate(-0.5f, 0f, -0.5f);

        // ── corps conique : trois tronçons de rayon décroissant ───────────
        MachineParts.cylinder(matrices, bit, 0.5f, 0.5f, 0.10f, 0.32f, 0.13f, 8,
                255, 255, 255, 255, light, overlay);
        MachineParts.cylinder(matrices, bit, 0.5f, 0.5f, -0.08f, 0.10f, 0.09f, 8,
                255, 255, 255, 255, light, overlay);
        MachineParts.cylinder(matrices, bit, 0.5f, 0.5f, -0.26f, -0.08f, 0.045f, 6,
                255, 255, 255, 255, light, overlay);

        // ── 3 lames hélicoïdales : c'est elles qui rendent la rotation lisible ──
        for (int i = 0; i < 3; i++) {
            matrices.push();
            matrices.translate(0.5f, 0f, 0.5f);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(i * 120f));
            MachineParts.box(matrices, bit, -0.015f, -0.20f, 0.055f, 0.015f, 0.28f, 0.145f,
                    255, 255, 255, 255, light, overlay);
            matrices.pop();
        }
        matrices.pop();
    }
}
