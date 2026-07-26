package gg.echelon.harbor.client.render;

import gg.echelon.harbor.client.ClientCosmetics;
import gg.echelon.harbor.game.Cosmetics;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import org.joml.Matrix4f;

import java.util.UUID;

/**
 * CHAPEAUX cosmétiques du JOUEUR. Rendu comme un FeatureRenderer enregistré sur
 * le {@link PlayerEntityRenderer} (via le callback Fabric) : il dessine APRÈS
 * l'armure → le cosmétique passe PAR-DESSUS, exactement ce qu'on veut. Cubes
 * colorés (pas de texture externe), ancrés sur le ModelPart tête, gabarit
 * {@code AquaticFinsFeature}.
 *
 * <p>Les CAPES ne sont plus gérées ici : elles utilisent le vrai rig de cape
 * vanilla via {@link CapeCosmeticFeature}.
 */
public class HatFeature extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {

    public HatFeature(FeatureRendererContext<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> ctx) {
        super(ctx);
    }

    @Override
    public void render(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                       AbstractClientPlayerEntity entity, float limbAngle, float limbDistance, float tickDelta,
                       float age, float headYaw, float headPitch) {
        if (entity.isInvisible()) return;
        UUID id = entity.getUuid();

        // ── CHAPEAU (ancré à la tête) ──────────────────────────────────
        Cosmetics.Cosmetic hat = ClientCosmetics.equipped(id, Cosmetics.Slot.HAT);
        if (hat != null) {
            PlayerEntityModel<AbstractClientPlayerEntity> model = getContextModel();
            matrices.push();
            model.head.rotate(matrices);
            drawHat(consumers, matrices.peek().getPositionMatrix(), hat.id(), hat.color());
            matrices.pop();
        }
        // NB : les CAPES ne sont plus rendues ici. Elles utilisent désormais le
        // VRAI rig de cape vanilla via CapeCosmeticFeature (même géométrie/physique).
    }

    // ── chapeaux (repère tête : +Y vers le bas, tête ~0.5 large, sommet y≈-0.5) ─
    private static void drawHat(VertexConsumerProvider consumers, Matrix4f m, String kind, int argb) {
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getLightning());
        float r = ((argb >> 16) & 0xFF) / 255f, g = ((argb >> 8) & 0xFF) / 255f, b = (argb & 0xFF) / 255f;
        switch (kind) {
            case "straw_hat" -> {
                // large bord plat + petit dôme
                box(vc, m, -0.42f, -0.55f, -0.42f, 0.42f, -0.50f, 0.42f, r, g, b, 1f);
                box(vc, m, -0.24f, -0.70f, -0.24f, 0.24f, -0.55f, 0.24f, r * 0.9f, g * 0.9f, b * 0.9f, 1f);
            }
            case "tricorne" -> {
                // trois pointes relevées + calotte sombre
                box(vc, m, -0.30f, -0.66f, -0.30f, 0.30f, -0.52f, 0.30f, r, g, b, 1f);
                box(vc, m, -0.40f, -0.60f, -0.10f, 0.40f, -0.52f, 0.10f, r, g, b, 1f);   // aile G↔D
                box(vc, m, -0.10f, -0.60f, -0.40f, 0.10f, -0.52f, 0.40f, r, g, b, 1f);   // aile avant↔arrière
                // cocarde or à l'avant
                box(vc, m, -0.05f, -0.63f, -0.42f, 0.05f, -0.55f, -0.34f, 0.95f, 0.78f, 0.22f, 1f);
            }
            case "crown" -> {
                // anneau + 4 pointes dorées
                box(vc, m, -0.28f, -0.62f, -0.28f, 0.28f, -0.52f, 0.28f, r, g, b, 1f);
                for (int i = 0; i < 4; i++) {
                    float sx = (i == 0 ? -0.24f : i == 1 ? 0.16f : i == 2 ? -0.24f : 0.16f);
                    float sz = (i < 2 ? -0.24f : 0.16f);
                    box(vc, m, sx, -0.74f, sz, sx + 0.08f, -0.62f, sz + 0.08f, r, g, b, 1f);
                }
                // gemme rouge frontale
                box(vc, m, -0.05f, -0.60f, -0.30f, 0.05f, -0.54f, -0.26f, 0.85f, 0.15f, 0.20f, 1f);
            }
            default -> box(vc, m, -0.28f, -0.62f, -0.28f, 0.28f, -0.52f, 0.28f, r, g, b, 1f);
        }
    }

    // ── helpers géométrie : cube plein double-face (repris d'AquaticFins) ─
    private static void box(VertexConsumer vc, Matrix4f m, float x0, float y0, float z0,
                            float x1, float y1, float z1, float r, float g, float b, float a) {
        // 6 faces
        quad(vc, m, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, a); // -Z
        quad(vc, m, x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1, r, g, b, a); // +Z
        quad(vc, m, x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1, r, g, b, a); // -X
        quad(vc, m, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, a); // +X
        quad(vc, m, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, r, g, b, a); // -Y (haut)
        quad(vc, m, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, a); // +Y (bas)
    }

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        // face arrière (winding inverse) : le cube reste plein sous tous les angles
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
    }
}
