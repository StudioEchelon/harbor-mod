package gg.echelon.harbor.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import gg.echelon.harbor.client.ClientState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Renderer de mesh triangulé (vrai OBJ-style : hexagones, losanges, chanfreins)
 * + animations PROCÉDURALES : recul ressort amorti au tir, séquence de reload avec easing.
 */
public class MeshRenderer {

    private final float[][] tris;   // 18 floats : 3×(x,y,z,u,v) + normale
    private final Identifier texture;

    // état d'anim client
    public static long lastShotNanos = 0;

    private Identifier texCent, texProc;
    private boolean skinnable = false;

    public MeshRenderer(String meshName, Identifier texture) {
        this.texture = texture;
        this.tris = load(meshName);
    }

    public MeshRenderer variants(Identifier cent, Identifier proc) {
        this.texCent = cent; this.texProc = proc; this.skinnable = true;
        return this;
    }

    /** Charge un mesh triangulé depuis les ressources. */
    public static float[][] load(String meshName) {
        var in = MeshRenderer.class.getResourceAsStream("/assets/harbor/mesh/" + meshName + ".mesh.json");
        JsonArray arr = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonArray("tris");
        float[][] out = new float[arr.size()][18];
        for (int i = 0; i < arr.size(); i++) {
            JsonArray t = arr.get(i).getAsJsonArray();
            for (int j = 0; j < 18; j++) out[i][j] = t.get(j).getAsFloat();
        }
        return out;
    }

    /** Charge un mesh MULTI-FRAMES ({"frames":[[tris]×N]}) — anims bakées depuis un GLB. */
    public static float[][][] loadFrames(String meshName) {
        var in = MeshRenderer.class.getResourceAsStream("/assets/harbor/mesh/" + meshName + ".mesh.json");
        JsonArray frames = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonArray("frames");
        float[][][] out = new float[frames.size()][][];
        for (int f = 0; f < frames.size(); f++) {
            JsonArray arr = frames.get(f).getAsJsonArray();
            float[][] tris = new float[arr.size()][18];
            for (int i = 0; i < arr.size(); i++) {
                JsonArray t = arr.get(i).getAsJsonArray();
                for (int j = 0; j < 18; j++) tris[i][j] = t.get(j).getAsFloat();
            }
            out[f] = tris;
        }
        return out;
    }

    /** Rendu brut d'un mesh (armures, props) — ghost = translucide émissif (xray Processus). */
    public static void renderRaw(MatrixStack matrices, VertexConsumerProvider consumers, int light,
                                 float[][] tris, Identifier tex, boolean ghost) {
        VertexConsumer vc = consumers.getBuffer(ghost
                ? RenderLayer.getEntityTranslucentEmissive(tex)
                : RenderLayer.getEntityCutoutNoCull(tex));
        Matrix4f mat = matrices.peek().getPositionMatrix();
        var entry = matrices.peek();
        float s = 1f / 16f;
        int a = ghost ? 150 : 255;
        for (float[] t : tris) {
            rawVertex(vc, mat, entry, t, 0, s, light, a);
            rawVertex(vc, mat, entry, t, 5, s, light, a);
            rawVertex(vc, mat, entry, t, 10, s, light, a);
            rawVertex(vc, mat, entry, t, 10, s, light, a);
        }
    }

    private static void rawVertex(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry entry,
                                  float[] t, int off, float s, int light, int alpha) {
        vc.vertex(mat, t[off] * s, t[off + 1] * s, t[off + 2] * s)
          .color(255, 255, 255, alpha)
          .texture(t[off + 3], t[off + 4])
          .overlay(OverlayTexture.DEFAULT_UV)
          .light(light)
          .normal(entry, t[15], t[16], t[17]);
    }

    /** Décalage 1re personne propre à cette arme (x, y, z — z négatif = vers l'avant). */
    private float fpX = 0, fpY = 0, fpZ = 0, fpScale = 1f;

    public MeshRenderer fpOffset(float x, float y, float z) {
        this.fpX = x; this.fpY = y; this.fpZ = z;
        return this;
    }

    public MeshRenderer fpScale(float k) { this.fpScale = k; return this; }

    /** Pièce tournante optionnelle (mèche de foreuse) : dessinée collée au corps. */
    private float[][] spinTris = null;
    private float spinOffX = 0, spinOffY = 0;

    public static float spinAngle = 0;   // pièce tournante : angle global (maj par le client)

    public MeshRenderer spinPart(float[][] tris, float offX, float offY) {
        this.spinTris = tris; this.spinOffX = offX; this.spinOffY = offY;
        return this;
    }

    public void render(ItemStack stack, ModelTransformationMode mode, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        // à fond de lunette : l'arme disparaît, l'overlay scope prend le relais
        if ((mode == ModelTransformationMode.FIRST_PERSON_RIGHT_HAND
                || mode == ModelTransformationMode.FIRST_PERSON_LEFT_HAND)
                && ClientState.aimingScoped && ClientState.aimProgress > 0.82f) {
            return;
        }
        matrices.push();
        applyModeTransform(mode, matrices);

        boolean fp = mode == ModelTransformationMode.FIRST_PERSON_RIGHT_HAND
                || mode == ModelTransformationMode.FIRST_PERSON_LEFT_HAND;
        if (fp) applyProceduralAnim(stack, matrices);

        Identifier tex = texture;
        boolean ghost = false;
        if (skinnable) {
            if (ClientState.skin == 1 && texCent != null) tex = texCent;
            else if (ClientState.skin == 2 && texProc != null) { tex = texProc; ghost = true; }
        }
        VertexConsumer vc = consumers.getBuffer(ghost
                ? RenderLayer.getEntityTranslucentEmissive(tex)
                : RenderLayer.getEntityCutoutNoCull(tex));
        Matrix4f mat = matrices.peek().getPositionMatrix();
        var normalMat = matrices.peek();
        float s = 1f / 16f;
        for (float[] t : tris) {
            // triangle rendu en quad (dernier sommet doublé) pour les layers quads
            vertex(vc, mat, normalMat, t, 0, s, light);
            vertex(vc, mat, normalMat, t, 5, s, light);
            vertex(vc, mat, normalMat, t, 10, s, light);
            vertex(vc, mat, normalMat, t, 10, s, light);
        }
        // mèche tournante : même espace que le corps, rotation sur son axe
        if (spinTris != null) {
            matrices.push();
            matrices.translate(spinOffX * s, spinOffY * s, 0);
            matrices.multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(
                    spinAngle));
            Matrix4f mat2 = matrices.peek().getPositionMatrix();
            var nm2 = matrices.peek();
            for (float[] t : spinTris) {
                vertex(vc, mat2, nm2, t, 0, s, light);
                vertex(vc, mat2, nm2, t, 5, s, light);
                vertex(vc, mat2, nm2, t, 10, s, light);
                vertex(vc, mat2, nm2, t, 10, s, light);
            }
            matrices.pop();
        }
        matrices.pop();
    }

    private void vertex(VertexConsumer vc, Matrix4f mat, MatrixStack.Entry entry,
                        float[] t, int off, float s, int light) {
        vc.vertex(mat, t[off] * s, t[off + 1] * s, t[off + 2] * s)
          .color(255, 255, 255, 255)
          .texture(t[off + 3], t[off + 4])
          .overlay(OverlayTexture.DEFAULT_UV)
          .light(light)
          .normal(entry, t[15], t[16], t[17]);
    }

    private void applyModeTransform(ModelTransformationMode mode, MatrixStack m) {
        switch (mode) {
            case FIRST_PERSON_RIGHT_HAND -> {
                float aim = ClientState.smoothAim(0.016f);
                float e = aim * aim * (3 - 2 * aim);   // smoothstep
                if (ClientState.aimingScoped) {
                    // montée vers l'œil avant le fondu vers la lunette plein écran
                    m.translate(lerp(0.70f, 0.5f, e), lerp(0.42f, 0.30f, e), lerp(0.52f, 0.9f, e));
                    m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(lerp(2f, 0f, e)));
                } else {
                    // ADS léger : recentrage discret, pas de plongée
                    m.translate(lerp(0.70f, 0.56f, e), lerp(0.42f, 0.40f, e), lerp(0.52f, 0.62f, e));
                    m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(lerp(2f, 1f, e)));
                }
                m.scale(0.92f * fpScale, 0.92f * fpScale, 0.92f * fpScale);
                m.translate(fpX, fpY, fpZ);
            }
            case FIRST_PERSON_LEFT_HAND -> {
                m.translate(0.30, 0.42, 0.52);
                m.scale(0.92f * fpScale, 0.92f * fpScale, 0.92f * fpScale);
                m.translate(fpX, fpY, fpZ);
            }
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                m.translate(0.5, 0.55, 0.6);
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(70));
                m.scale(0.55f, 0.55f, 0.55f);
            }
            case GUI -> {
                m.translate(0.5, 0.45, 0.5);
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(25));
                m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(45));
                m.scale(0.42f, 0.42f, 0.42f);
            }
            case GROUND -> {
                m.translate(0.5, 0.4, 0.5);
                m.scale(0.35f, 0.35f, 0.35f);
            }
            default -> {
                m.translate(0.5, 0.5, 0.5);
                m.scale(0.5f, 0.5f, 0.5f);
            }
        }
    }

    /** Recul ressort amorti + reload avec easing cubique. */
    private void applyProceduralAnim(ItemStack stack, MatrixStack m) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return;

        // ── reload : lu depuis le NBT synchronisé
        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (data != null) {
            long reloadUntil = data.copyNbt().getLong("reload_until");
            long now = client.world.getTime();
            if (reloadUntil > now) {
                long total = data.copyNbt().contains("reload_total") ? data.copyNbt().getLong("reload_total") : 30;
                float p = 1f - (reloadUntil - now - client.getRenderTickCounter().getTickDelta(true)) / (float) total;
                p = Math.max(0f, Math.min(1f, p));
                // profil : bascule (0→.25), maintien, retour (.75→1) — easing cubique
                float tilt = p < 0.25f ? ease(p / 0.25f)
                        : p > 0.75f ? 1f - ease((p - 0.75f) / 0.25f) : 1f;
                m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(28f * tilt));
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(14f * tilt));
                m.translate(0, -0.12f * tilt, 0);
                return;
            }
        }

        // ── DYNAMIQUE DE MOUVEMENT : bob de course, sprint, sway de visée, saut/atterrissage
        var pl = MinecraftClient.getInstance().player;
        if (pl != null) {
            long fn = System.nanoTime();
            float dt = gg.echelon.harbor.client.ClientState.lastFrameNanos == 0 ? 0.016f
                    : Math.min(0.05f, (fn - gg.echelon.harbor.client.ClientState.lastFrameNanos) / 1e9f);
            gg.echelon.harbor.client.ClientState.lastFrameNanos = fn;
            var CS = gg.echelon.harbor.client.ClientState.class;   // (lisibilité)
            float aimE = gg.echelon.harbor.client.ClientState.aimProgress;

            // vitesse lissée → phase de bob
            float speed = (float) pl.getVelocity().horizontalLength();
            gg.echelon.harbor.client.ClientState.smoothSpeed +=
                    (speed - gg.echelon.harbor.client.ClientState.smoothSpeed) * Math.min(1, dt * 10);
            gg.echelon.harbor.client.ClientState.bobPhase +=
                    gg.echelon.harbor.client.ClientState.smoothSpeed * dt * 34f;
            float amp = Math.min(1f, gg.echelon.harbor.client.ClientState.smoothSpeed / 0.22f) * (1f - aimE * 0.85f);
            float bp = gg.echelon.harbor.client.ClientState.bobPhase;
            // bob en 8 : latéral sin, vertical |cos| (double fréquence perçue)
            m.translate(Math.sin(bp) * 0.032f * amp, -Math.abs(Math.cos(bp)) * 0.042f * amp, 0);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees((float) Math.sin(bp) * 2.2f * amp));

            // pose SNEAK : arme baissée, plaquée, prête (précision)
            boolean sneaking = pl.isSneaking();
            gg.echelon.harbor.client.ClientState.sneakProg +=
                    ((sneaking ? 1f : 0f) - gg.echelon.harbor.client.ClientState.sneakProg) * Math.min(1, dt * 9);
            float sn = gg.echelon.harbor.client.ClientState.sneakProg;
            if (sn > 0.01f) {
                m.translate(0.03f * sn, -0.055f * sn * (1f - aimE), 0.045f * sn);
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(5.5f * sn * (1f - aimE)));
                m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-7f * sn * (1f - aimE)));
                m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-4f * sn * (1f - aimE)));
            }

            // pose de SPRINT : l'arme se couche vers l'intérieur
            boolean sprinting = pl.isSprinting() && aimE < 0.2f
                    && !gg.echelon.harbor.client.ClientState.firingLaser;
            gg.echelon.harbor.client.ClientState.sprintProg +=
                    ((sprinting ? 1f : 0f) - gg.echelon.harbor.client.ClientState.sprintProg) * Math.min(1, dt * 8);
            float sp = gg.echelon.harbor.client.ClientState.sprintProg;
            if (sp > 0.01f) {
                m.translate(-0.05f * sp, -0.09f * sp, 0.06f * sp);
                m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(30f * sp));
                m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(14f * sp));
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(8f * sp));
            }

            // SWAY : l'arme traîne derrière la souris (retard élastique)
            float dyaw = net.minecraft.util.math.MathHelper.wrapDegrees(
                    pl.getYaw() - gg.echelon.harbor.client.ClientState.lastYaw);
            float dpitch = pl.getPitch() - gg.echelon.harbor.client.ClientState.lastPitch;
            gg.echelon.harbor.client.ClientState.lastYaw = pl.getYaw();
            gg.echelon.harbor.client.ClientState.lastPitch = pl.getPitch();
            dyaw = net.minecraft.util.math.MathHelper.clamp(dyaw, -10f, 10f);
            dpitch = net.minecraft.util.math.MathHelper.clamp(dpitch, -10f, 10f);
            gg.echelon.harbor.client.ClientState.swayYaw +=
                    (dyaw - gg.echelon.harbor.client.ClientState.swayYaw) * Math.min(1, dt * 14);
            gg.echelon.harbor.client.ClientState.swayPitch +=
                    (dpitch - gg.echelon.harbor.client.ClientState.swayPitch) * Math.min(1, dt * 14);
            float swF = 1f - aimE * 0.7f;
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-gg.echelon.harbor.client.ClientState.swayYaw * 0.9f * swF));
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(gg.echelon.harbor.client.ClientState.swayPitch * 0.6f * swF));
            m.translate(-gg.echelon.harbor.client.ClientState.swayYaw * 0.0035f * swF,
                    gg.echelon.harbor.client.ClientState.swayPitch * 0.0025f * swF, 0);

            // SAUT : l'arme flotte avec la vitesse verticale · ATTERRISSAGE : gros dip amorti
            float vy = (float) pl.getVelocity().y;
            if (!pl.isOnGround()) {
                gg.echelon.harbor.client.ClientState.airVy = vy;
                m.translate(0, net.minecraft.util.math.MathHelper.clamp(vy * 0.045f, -0.05f, 0.07f), 0);
                gg.echelon.harbor.client.ClientState.wasAir = true;
            } else if (gg.echelon.harbor.client.ClientState.wasAir) {
                gg.echelon.harbor.client.ClientState.wasAir = false;
                gg.echelon.harbor.client.ClientState.landNanos = fn;
                gg.echelon.harbor.client.ClientState.landStrength =
                        net.minecraft.util.math.MathHelper.clamp(-gg.echelon.harbor.client.ClientState.airVy * 1.6f, 0.15f, 1f);
            }
            double landAge = (fn - gg.echelon.harbor.client.ClientState.landNanos) / 1e9;
            if (landAge < 0.32 && gg.echelon.harbor.client.ClientState.landNanos > 0) {
                float lk = (float) Math.sin(landAge / 0.32 * Math.PI)
                        * gg.echelon.harbor.client.ClientState.landStrength;
                m.translate(0, -0.11f * lk, 0.02f * lk);
                m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(7f * lk));
            }
        }

        // ── inspection : barrel-roll 360° + petit lancer (1,1 s, easing sinus)
        double it = (System.nanoTime() - gg.echelon.harbor.client.ClientState.inspectNanos) / 1e9;
        if (it < 1.1) {
            float p = (float) (it / 1.1);
            float e2 = (float) (0.5 - 0.5 * Math.cos(p * Math.PI));   // easeInOut
            m.translate(0, 0.12f * (float) Math.sin(p * Math.PI), 0);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(360f * e2));
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(20f * (float) Math.sin(p * Math.PI * 2)));
        }

        // ── tir : ressort amorti (kick sec, retour avec micro-oscillation)
        double dt = (System.nanoTime() - lastShotNanos) / 1_000_000_000.0;
        if (dt < 0.45) {
            float st = ClientState.recoilStrength;
            float k = (float) (Math.exp(-dt * 9.0) * Math.cos(dt * 24.0)) * st;
            long seed = gg.echelon.harbor.client.ClientState.lastShotVisualNanos;
            float side = (seed % 2 == 0 ? 1f : -1f);
            m.translate(side * 0.010f * k, 0.018f * k, 0.17f * k);
            m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-7.5f * k));
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(side * 2.4f * k));
            m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(side * 1.6f * k));
        }
        // micro-sway respiration
        float t = (System.nanoTime() % 4_000_000_000L) / 4_000_000_000f * (float) (Math.PI * 2);
        m.translate(Math.sin(t) * 0.004f, Math.sin(t * 2) * 0.003f, 0);
    }

    private static float ease(float x) { return x * x * (3 - 2 * x); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
