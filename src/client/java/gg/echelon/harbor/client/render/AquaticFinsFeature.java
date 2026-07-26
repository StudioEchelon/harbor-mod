package gg.echelon.harbor.client.render;

import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.EntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import org.joml.Matrix4f;

import java.util.function.Function;

/**
 * NAGEOIRES BIOLUMINESCENTES des monstres aquatiques : crête dorsale du
 * creeper des abysses, épines de corail de l'archer du récif, tentacules
 * d'algues de l'enderman des profondeurs. Dessinées par-dessus le modèle
 * vanilla, animées par la houle du temps.
 */
public class AquaticFinsFeature<T extends LivingEntity, M extends EntityModel<T>>
        extends FeatureRenderer<T, M> {

    public enum Kind { CREEPER, ARCHER, ENDERMAN }

    private final Kind kind;
    private final Function<M, ModelPart> body;
    private final Function<M, ModelPart> head;

    public AquaticFinsFeature(FeatureRendererContext<T, M> ctx, Kind kind,
                              Function<M, ModelPart> body, Function<M, ModelPart> head) {
        super(ctx);
        this.kind = kind;
        this.body = body;
        this.head = head;
    }

    @Override
    public void render(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                       T entity, float limbAngle, float limbDistance, float tickDelta,
                       float age, float headYaw, float headPitch) {
        ModelPart part = body.apply(getContextModel());
        matrices.push();
        part.rotate(matrices);
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getLightning());
        Matrix4f m = matrices.peek().getPositionMatrix();
        float sway = (float) Math.sin(age * 0.12f) * 0.06f;

        switch (kind) {
            case CREEPER -> {
                // crête dorsale en dents de scie + nageoires latérales, teal lumineux
                for (int i = 0; i < 5; i++) {
                    float y0 = 0.02f + i * 0.15f;
                    float ext = 0.16f + (i == 2 ? 0.07f : 0f) + sway * (i % 2 == 0 ? 1 : -1);
                    tri(vc, m, 0, y0, 0.14f, 0, y0 + 0.13f, 0.14f, 0, y0 + 0.065f, 0.14f + ext,
                            0.16f, 0.85f, 0.60f, 0.9f);
                }
                fin(vc, m, -0.20f, 0.28f, 0, -0.42f, 0.36f, sway, 0.14f, 0.75f, 0.55f);
                fin(vc, m, 0.20f, 0.28f, 0, 0.42f, 0.36f, -sway, 0.14f, 0.75f, 0.55f);
            }
            case ARCHER -> {
                // épines de corail le long de la colonne + touffes d'épaules
                for (int i = 0; i < 4; i++) {
                    float y0 = 0.05f + i * 0.16f;
                    float ext = 0.13f + sway * (i % 2 == 0 ? 1 : -1);
                    tri(vc, m, 0, y0, 0.10f, 0, y0 + 0.11f, 0.10f, 0, y0 + 0.055f, 0.10f + ext,
                            1.0f, 0.45f, 0.30f, 0.9f);
                }
                tri(vc, m, -0.28f, 0.02f, 0, -0.28f, 0.02f, 0.10f, -0.44f, -0.14f + sway, 0.05f,
                        1.0f, 0.55f, 0.35f, 0.85f);
                tri(vc, m, 0.28f, 0.02f, 0, 0.28f, 0.02f, 0.10f, 0.44f, -0.14f - sway, 0.05f,
                        1.0f, 0.55f, 0.35f, 0.85f);
            }
            case ENDERMAN -> {
                // tentacules d'algues qui ondulent depuis les épaules + voile dorsal
                for (int s = -1; s <= 1; s += 2) {
                    float x = 0.30f * s;
                    float px = x, py = 0.05f, pz = 0.10f;
                    for (int i = 0; i < 4; i++) {
                        float wob = (float) Math.sin(age * 0.14f + i * 1.1f + s) * 0.09f;
                        float nx = px + wob * 0.4f, ny = py + 0.20f, nz = pz + 0.10f + wob;
                        float a = 0.85f - i * 0.15f;
                        quad(vc, m, px - 0.03f, py, pz, px + 0.03f, py, pz,
                                nx + 0.03f, ny, nz, nx - 0.03f, ny, nz,
                                0.10f, 0.55f + i * 0.08f, 0.60f + i * 0.08f, a);
                        px = nx; py = ny; pz = nz;
                    }
                }
                for (int i = 0; i < 3; i++) {
                    float y0 = 0.10f + i * 0.22f;
                    tri(vc, m, 0, y0, 0.12f, 0, y0 + 0.18f, 0.12f, 0, y0 + 0.09f, 0.30f + sway,
                            0.12f, 0.45f, 0.55f, 0.8f);
                }
            }
        }
        matrices.pop();

        // ── YEUX LUMINEUX (ancrés à la tête, pulsent doucement) ────────
        ModelPart h = head.apply(getContextModel());
        matrices.push();
        h.rotate(matrices);
        Matrix4f hm = matrices.peek().getPositionMatrix();
        float pulse = 0.75f + 0.25f * (float) Math.sin(age * 0.18f);
        float er, eg, eb, es;
        switch (kind) {
            case CREEPER -> { er = 0.30f; eg = 1.0f; eb = 0.70f; es = 0.075f; }
            case ARCHER -> { er = 1.0f; eg = 0.55f; eb = 0.20f; es = 0.065f; }
            default -> { er = 0.25f; eg = 0.95f; eb = 1.0f; es = 0.09f; }     // enderman : grand regard cyan
        }
        for (int sgn = -1; sgn <= 1; sgn += 2) {
            float ex = 0.115f * sgn, ey = -0.28f, ez = -0.253f;
            eye(vcOf(consumers), hm, ex, ey, ez, es, er * pulse, eg * pulse, eb * pulse);
            // pupille plus intense
            eye(vcOf(consumers), hm, ex, ey, ez - 0.002f, es * 0.45f,
                    Math.min(1f, er * 1.3f), Math.min(1f, eg * 1.3f), Math.min(1f, eb * 1.3f));
        }
        matrices.pop();
    }

    private static VertexConsumer vcOf(VertexConsumerProvider consumers) {
        return consumers.getBuffer(RenderLayer.getLightning());
    }

    private static void eye(VertexConsumer vc, Matrix4f m, float x, float y, float z,
                            float s, float r, float g, float b) {
        vc.vertex(m, x - s, y - s, z).color(r, g, b, 1f);
        vc.vertex(m, x - s, y + s, z).color(r, g, b, 1f);
        vc.vertex(m, x + s, y + s, z).color(r, g, b, 1f);
        vc.vertex(m, x + s, y - s, z).color(r, g, b, 1f);
    }

    /** nageoire latérale : triangle attaché au flanc. */
    private static void fin(VertexConsumer vc, Matrix4f m, float x0, float y0, float z0,
                            float x1, float y1, float sway, float r, float g, float b) {
        tri(vc, m, x0, y0 - 0.10f, z0, x0, y0 + 0.10f, z0, x1, y1 + sway, z0 + 0.05f, r, g, b, 0.85f);
    }

    private static void tri(VertexConsumer vc, Matrix4f m, float x1, float y1, float z1,
                            float x2, float y2, float z2, float x3, float y3, float z3,
                            float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
    }

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        vc.vertex(m, x4, y4, z4).color(r, g, b, a);
        vc.vertex(m, x3, y3, z3).color(r, g, b, a);
        vc.vertex(m, x2, y2, z2).color(r, g, b, a);
        vc.vertex(m, x1, y1, z1).color(r, g, b, a);
    }
}
