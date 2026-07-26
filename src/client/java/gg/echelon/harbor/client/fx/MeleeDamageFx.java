package gg.echelon.harbor.client.fx;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * CHIFFRES DE DÉGÂTS FLOTTANTS — pattern billboard de {@link HealthBarFx}
 * (WorldRenderEvents.AFTER_ENTITIES + {@link BillboardText}).
 *
 * <p>À chaque coup, un nombre apparaît au-dessus de la cible, monte et s'efface
 * (~0,9 s) : ROUGE en temps normal, OR + plus gros sur coup critique. Position
 * d'origine mémorisée + petit décalage horizontal aléatoire pour éviter que les
 * nombres se superposent en enchaînant les coups.</p>
 */
public final class MeleeDamageFx {

    private static final class Pop {
        final Vec3d origin; final String text; final boolean crit;
        final float jitterX; final long start;
        Pop(Vec3d o, String t, boolean c, float jx, long s) {
            origin = o; text = t; crit = c; jitterX = jx; start = s;
        }
    }

    private static final List<Pop> POPS = new ArrayList<>();
    private static final long LIFE_MS = 900;

    private MeleeDamageFx() {}

    /** Ajoute un chiffre au-dessus de l'entité visée (id résolu client-side). */
    public static void add(int victimId, float amount, boolean crit) {
        var mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        Entity e = mc.world.getEntityById(victimId);
        if (e == null) return;
        Vec3d origin = new Vec3d(e.getX(), e.getBodyY(1.0) + 0.4, e.getZ());
        String t = (crit ? "✦ " : "") + trim(amount);
        float jitter = (mc.world.random.nextFloat() - 0.5f) * 14f;
        synchronized (POPS) {
            POPS.add(new Pop(origin, t, crit, jitter, System.currentTimeMillis()));
            if (POPS.size() > 64) POPS.remove(0);
        }
    }

    private static String trim(float v) {
        return v >= 10f ? String.valueOf(Math.round(v))
                : String.valueOf(Math.round(v * 10f) / 10f);
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.options.hudHidden) return;
        long now = System.currentTimeMillis();
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;

        synchronized (POPS) {
            POPS.removeIf(p -> now - p.start > LIFE_MS);
            for (Pop p : POPS) {
                float age = (now - p.start) / (float) LIFE_MS;   // 0..1
                float rise = age * 0.75f;                        // monte de 0,75 bloc
                float fade = age < 0.7f ? 1f : 1f - (age - 0.7f) / 0.3f;   // fond sur la fin
                float pop = age < 0.12f ? age / 0.12f : 1f;      // petit « pop » d'échelle
                if (fade <= 0.02f) continue;

                ms.push();
                ms.translate(p.origin.x - cp.x, p.origin.y + rise - cp.y, p.origin.z - cp.z);
                ms.multiply(cam.getRotation());
                float sc = (p.crit ? 0.032f : 0.026f) * (0.6f + 0.4f * pop);
                ms.scale(-sc, -sc, sc);
                Matrix4f m = ms.peek().getPositionMatrix();

                Text label = Text.literal(p.text);
                float w = tr.getWidth(label);
                int alpha = (int) (fade * 255f);
                int argb = (alpha << 24) | (p.crit ? 0xFFD54A : 0xFF5347);   // or / rouge
                int shadow = ((int) (fade * 160f) << 24);                    // ombre noire fondue
                // ombre portée puis texte, comme les autres billboards
                BillboardText.draw(tr, label, -w / 2f + p.jitterX + 0.7f, 0.7f, shadow,
                        ms, context.consumers());
                BillboardText.draw(tr, label, -w / 2f + p.jitterX, 0f, argb,
                        ms, context.consumers());
                ms.pop();
            }
        }
    }
}
