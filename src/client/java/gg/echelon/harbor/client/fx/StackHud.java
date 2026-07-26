package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.network.StackSizePayload;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BADGE DE PILE au-dessus des mobs stickés ({@code stackSize > 1}). Petit
 * panneau SDF navy Harbor + liseré vert, texte « ×N » en font harbor:smooth.
 * Billboard face caméra, fondu selon la distance. Zéro allocation par frame :
 * le {@link Text} est mis en cache par valeur de compteur, l'état réutilisé.
 *
 * Le compteur vient du serveur via {@link StackSizePayload} (envoyé À LA
 * VARIATION et au début de tracking — jamais par tick). N'affiche RIEN pour les
 * mobs vanilla (jamais présents dans {@link #COUNTS}).
 */
public final class StackHud {

    /** entityId → dernier compteur reçu (0 = plus stické). */
    private static final Map<Integer, Integer> COUNTS = new ConcurrentHashMap<>();

    /** cache du Text par compteur, pour ne pas rebâtir « ×N » à chaque frame. */
    private static int cachedN = -1;
    private static Text cachedLabel;

    private static final float RANGE = 32f;
    private static final float FADE_START = 22f;

    private StackHud() {}

    /** reçoit une mise à jour serveur (thread réseau → map concurrente). */
    public static void handle(StackSizePayload p) {
        if (p.stackSize() > 1) COUNTS.put(p.entityId(), p.stackSize());
        else COUNTS.remove(p.entityId());
    }

    public static void render(WorldRenderContext context) {
        if (COUNTS.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || mc.options.hudHidden) return;

        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;
        float tickDelta = context.tickCounter().getTickDelta(false);

        for (var it = COUNTS.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Entity ent = mc.world.getEntityById(e.getKey());
            if (!(ent instanceof LivingEntity le) || !le.isAlive()) { it.remove(); continue; }
            int n = e.getValue();
            if (n <= 1) { it.remove(); continue; }

            double distSq = le.squaredDistanceTo(cp.x, cp.y, cp.z);
            if (distSq > RANGE * RANGE) continue;
            float dist = (float) Math.sqrt(distSq);
            float fade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
            if (fade <= 0.02f) continue;

            var p = le.getLerpedPos(tickDelta);
            // au-dessus de la tête (et de l'éventuelle healthbar)
            double y = le.getHeight() + 0.95;

            ms.push();
            ms.translate(p.x - cp.x, p.y + y - cp.y, p.z - cp.z);
            ms.multiply(cam.getRotation());
            float sc = 0.020f;
            ms.scale(-sc, -sc, sc);              // convention nametag : +y vers le BAS
            Matrix4f m = ms.peek().getPositionMatrix();

            // label ×N mis en cache
            if (n != cachedN || cachedLabel == null) {
                cachedN = n;
                cachedLabel = Text.literal("×" + n)
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(0x5AE68C)));
            }
            Text label = cachedLabel;
            float tw = tr.getWidth(label);
            float hw = tw / 2f + 3.5f, hh = 5.5f, c = 2.2f;

            // ═══ PASSE 1 : LA case (fond navy opaque + fin liseré vert, quads
            // disjoints aux bons z) — une seule passe getDebugQuads, rien d'entrelacé ═══
            BillboardText.panel(m, context.consumers(), -hw, -hh, hw, hh, c,
                    0xFF0D181E, 0xF25AE68C, fade);

            // ═══ PASSE 2 : texte, flushé et nettement devant le panneau ═══
            BillboardText.flush(context.consumers());
            BillboardText.draw(tr, label, -tw / 2f, -3.9f,
                    BillboardText.whiteAlpha(fade), ms, context.consumers());

            ms.pop();
        }
    }
}
