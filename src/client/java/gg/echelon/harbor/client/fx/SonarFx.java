package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.entity.SubmarineEntity;
import gg.echelon.harbor.game.Pressure;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * SONAR SOUS-MARIN (100 % client) : ondes circulaires world-space qui
 * s'étendent et fondent autour du plongeur/sous-marin, ping sonore discret,
 * et mini-radar HUD circulaire qui révèle brièvement les entités proches.
 * Ping manuel à la touche (B) ou automatique toutes les 5 s en plongée
 * profonde. Aucune allocation par frame (blips capturés une fois par ping).
 */
public final class SonarFx {

    private static final float RANGE = 24f;        // portée du sonar (blocs)
    private static final long WAVE_MS = 2600;      // vie d'une onde world-space
    private static final long RADAR_MS = 4500;     // vie du radar HUD
    private static final long AUTO_MS = 5000;      // période du ping auto
    private static final int DEEP = 15;            // profondeur "plongée profonde"

    /** une entité révélée : offset relatif au ping + hostilité. */
    private record Blip(float dx, float dy, float dz, boolean hostile) {}

    private static long pingAt = Long.MIN_VALUE;
    private static Vec3d origin = Vec3d.ZERO;
    private static final List<Blip> blips = new ArrayList<>();
    private static long lastAuto = 0;

    private SonarFx() {}

    public static void init() {
        KeyBinding key = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.harbor.sonar", GLFW.GLFW_KEY_B, "key.category.harbor"));

        ClientPerf.tick("sonar-tick", client -> {
            if (client.player == null || client.world == null) return;
            boolean under = underwater(client);
            while (key.wasPressed()) {
                if (under) ping(client);
            }
            // ping automatique en plongée PROFONDE
            long now = Util.getMeasuringTimeMs();
            if (under && depth(client) > DEEP && now - lastAuto > AUTO_MS) {
                ping(client);
            }
        });

        ClientPerf.world("sonar-waves", SonarFx::renderWaves);
        ClientPerf.hud("sonar-radar", (ctx, tick) -> renderRadar(ctx));
    }

    /** sous l'eau : en nage submergée ou aux commandes du sous-marin immergé. */
    private static boolean underwater(MinecraftClient mc) {
        if (mc.player.isSubmergedInWater()) return true;
        return mc.player.getVehicle() instanceof SubmarineEntity sub && sub.isSubmergedInWater();
    }

    private static int depth(MinecraftClient mc) {
        Entity ref = mc.player.getVehicle() instanceof SubmarineEntity sub ? sub : mc.player;
        return (int) Math.floor(Pressure.SEA_LEVEL - ref.getY());
    }

    /** lance un ping : capture les entités proches + son + départ des ondes. */
    private static void ping(MinecraftClient mc) {
        long now = Util.getMeasuringTimeMs();
        pingAt = now;
        lastAuto = now;
        Entity ref = mc.player.getVehicle() instanceof SubmarineEntity sub ? sub : mc.player;
        origin = ref.getPos();

        blips.clear();
        for (Entity ent : mc.world.getEntities()) {
            if (!(ent instanceof LivingEntity) || ent == mc.player || ent == ref) continue;
            double d2 = ent.squaredDistanceTo(origin);
            if (d2 > RANGE * RANGE) continue;
            blips.add(new Blip((float) (ent.getX() - origin.x), (float) (ent.getY() - origin.y),
                    (float) (ent.getZ() - origin.z), ent instanceof Monster));
        }
        // ping discret : cloche de note block, pitch bas
        mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(), 0.45f, 0.55f);
    }

    // ── ONDES WORLD-SPACE ─────────────────────────────────────────────────────

    private static void renderWaves(WorldRenderContext context) {
        long age = Util.getMeasuringTimeMs() - pingAt;
        if (age < 0 || age > WAVE_MS) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;

        MatrixStack ms = context.matrixStack();
        var cp = context.camera().getPos();
        ms.push();
        ms.translate(origin.x - cp.x, origin.y - cp.y + 0.15, origin.z - cp.z);
        Matrix4f m = ms.peek().getPositionMatrix();
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());

        // deux anneaux décalés qui grossissent et fondent
        ring(vc, m, age);
        if (age > 550) ring(vc, m, age - 550);
        ms.pop();
    }

    /** anneau horizontal plat de 48 segments, rayon et alpha selon l'âge. */
    private static void ring(VertexConsumer vc, Matrix4f m, long age) {
        float k = age / (float) WAVE_MS;                 // 0 → 1
        if (k < 0 || k > 1) return;
        float r = 1.0f + k * (RANGE - 1.0f);
        float a = (1f - k) * 0.45f;
        float th = 0.30f + k * 0.55f;                    // l'onde s'épaissit en fondant
        int seg = 48;
        // vert Harbor 0x5AE68C en additive
        float cr = 0.35f, cg = 0.90f, cb = 0.55f;
        for (int i = 0; i < seg; i++) {
            double a0 = (Math.PI * 2 * i) / seg, a1 = (Math.PI * 2 * (i + 1)) / seg;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            vc.vertex(m, c0 * r, 0, s0 * r).color(cr, cg, cb, a);
            vc.vertex(m, c0 * (r + th), 0, s0 * (r + th)).color(cr, cg, cb, a * 0.3f);
            vc.vertex(m, c1 * (r + th), 0, s1 * (r + th)).color(cr, cg, cb, a * 0.3f);
            vc.vertex(m, c1 * r, 0, s1 * r).color(cr, cg, cb, a);
        }
    }

    // ── MINI-RADAR HUD ────────────────────────────────────────────────────────

    private static void renderRadar(DrawContext ctx) {
        long age = Util.getMeasuringTimeMs() - pingAt;
        if (age < 0 || age > RADAR_MS) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;

        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        float R = 34;                                    // rayon du cadran
        float cx = sw - R - 10, cy = sh - R - 52;        // au-dessus de la hotbar, à droite
        float fade = age > RADAR_MS - 600 ? (RADAR_MS - age) / 600f : 1f;

        // cadran : disque navy SDF + liserés concentriques
        int panel = ((int) (fade * 0xC8) << 24) | 0x0D181E;
        HarborShaders.rrect(ctx, cx - R, cy - R, R * 2, R * 2, R, panel, 0, 0, 0.07f);
        HarborShaders.outline(ctx, cx - R, cy - R, R * 2, R * 2, R, 1.2f,
                ((int) (fade * 0x66) << 24) | 0x5AE68C);
        HarborShaders.outline(ctx, cx - R * 0.62f, cy - R * 0.62f, R * 1.24f, R * 1.24f,
                R * 0.62f, 1f, ((int) (fade * 0x28) << 24) | 0x5AE68C);

        // onde de balayage : anneau qui reproduit l'onde world-space
        float k = MathHelper.clamp(age / (float) WAVE_MS, 0f, 1f);
        if (k < 1f) {
            float rr = 3 + k * (R - 6);
            HarborShaders.outline(ctx, cx - rr, cy - rr, rr * 2, rr * 2, rr, 1.4f,
                    ((int) ((1 - k) * fade * 0xB4) << 24) | 0x5AE68C);
        }

        // point central (toi)
        HarborShaders.rrect(ctx, cx - 1.5f, cy - 1.5f, 3, 3, 1.5f,
                ((int) (fade * 0xFF) << 24) | 0xF2E9DA);

        // blips : révélés quand l'onde les atteint, puis ils fondent
        float scale = (R - 6) / RANGE;
        for (Blip b : blips) {
            float dist = (float) Math.sqrt(b.dx() * b.dx() + b.dz() * b.dz());
            if (k < 1f && dist > k * RANGE) continue;    // pas encore balayé
            float bx = cx + b.dx() * scale, by = cy + b.dz() * scale;
            int col = b.hostile() ? 0xFF5A4E : 0x5AE68C;
            float pulse = 0.7f + 0.3f * (float) Math.sin(age / 180.0 + dist);
            HarborShaders.rrect(ctx, bx - 1.8f, by - 1.8f, 3.6f, 3.6f, 1.8f,
                    ((int) (fade * pulse * 0xFF) << 24) | col);
        }

        // libellé discret
        var tr = mc.textRenderer;
        var label = HarborUi.t("SONAR");
        ctx.drawText(tr, label, (int) (cx - tr.getWidth(label) / 2f), (int) (cy + R + 3),
                ((int) (fade * 0x99) << 24) | 0x5AE68C, false);
    }
}
