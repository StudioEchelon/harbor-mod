package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.HarborUi;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HUD FLOTTANT au-dessus de la plateforme offshore : billboard face caméra
 * montrant le brut récolté (barils / capacité) sous forme de jauge, le débit,
 * et un pictogramme « PLEIN ! » quand le réservoir déborde. DA Harbor (navy +
 * vert menthe). Alimenté par {@link gg.echelon.harbor.network.OffshoreHudPayload}
 * (sync léger, à la variation). ZÉRO allocation par frame : Text mis en cache et
 * ne se reconstruit qu'au changement de valeur. Passes formes/texte séparées
 * (jamais deux VertexConsumers entrelacés).
 */
public final class OffshoreHud {

    /** état mutable par plateforme (réutilisé — pas de record recréé par frame). */
    public static final class State {
        int level, barrels, capacity, ratePerMin;
        boolean full;
        long lastSeen;
        float shownFill;             // remplissage lissé [0..1]
        Text label, gauge;           // textes en cache
        int labelBarrels = -1, labelLevel = -1;
    }

    /** map alimentée par le receiver réseau (clé = pos immuable). */
    public static final Map<BlockPos, State> RIGS = new ConcurrentHashMap<>();

    private static final float RANGE = 40f;
    private static final float FADE_START = 30f;
    private static final int NAVY  = 0xFF0D181E;
    private static final int GREEN = 0xFF5AE68C;

    private OffshoreHud() {}

    /** appelé par le receiver client à réception d'un OffshoreHudPayload. */
    public static void put(BlockPos pos, int level, int barrels, int capacity, int ratePerMin, boolean full) {
        State s = RIGS.computeIfAbsent(pos.toImmutable(), p -> new State());
        s.level = level;
        s.barrels = barrels;
        s.capacity = capacity;
        s.ratePerMin = ratePerMin;
        s.full = full;
        s.lastSeen = Util.getMeasuringTimeMs();
    }

    public static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || mc.options.hudHidden || RIGS.isEmpty()) return;
        long now = Util.getMeasuringTimeMs();
        var cam = context.camera();
        var cp = cam.getPos();
        MatrixStack ms = context.matrixStack();
        TextRenderer tr = mc.textRenderer;

        RIGS.entrySet().removeIf(e -> now - e.getValue().lastSeen > 8000);

        for (Map.Entry<BlockPos, State> e : RIGS.entrySet()) {
            BlockPos pos = e.getKey();
            State s = e.getValue();

            double cx = pos.getX() + 0.5, cy = pos.getY() + 1.7, cz = pos.getZ() + 0.5;
            double dx = cx - cp.x, dy = cy - cp.y, dz = cz - cp.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > RANGE * RANGE) continue;
            float dist = (float) Math.sqrt(distSq);
            float fade = MathHelper.clamp(1f - (dist - FADE_START) / (RANGE - FADE_START), 0f, 1f);
            if (fade <= 0.02f) continue;

            float target = s.capacity > 0 ? MathHelper.clamp((float) s.barrels / s.capacity, 0f, 1f) : 0f;
            s.shownFill = MathHelper.lerp(0.18f, s.shownFill, target);

            // rebuild des textes seulement au changement de valeur
            if (s.labelBarrels != s.barrels || s.labelLevel != s.level) {
                s.labelBarrels = s.barrels;
                s.labelLevel = s.level;
                s.gauge = Text.literal(s.barrels + " / " + s.capacity + " barils")
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(0xF2E9DA)));
                s.label = Text.literal(s.full ? "⛽ PLEIN !" : "⛽ +" + s.ratePerMin + "/min  ·  NIV " + s.level)
                        .setStyle(HarborUi.FONT.withColor(TextColor.fromRgb(s.full ? 0xFFC85A : 0x5AE68C)));
            }

            float bob = (float) Math.sin(now * 0.0022 + pos.getX() * 0.7 + pos.getZ() * 0.3) * 0.03f;

            ms.push();
            ms.translate(dx, dy + bob, dz);
            ms.multiply(cam.getRotation());
            float sc = 0.022f;
            ms.scale(-sc, -sc, sc);                 // convention nametag (+y vers le bas)
            Matrix4f m = ms.peek().getPositionMatrix();

            float hw = 26f, h = 5f, c = h * 0.5f;

            // ── PASSE 1 : LA jauge, formes disjointes, aucun glow additif ──
            // (avant : fond + fill + reflet lightning empilés au même z = brouillard.
            //  Ici : fond opaque au plan panneau, fill opaque DEVANT, net.)
            VertexConsumer solid = context.consumers().getBuffer(RenderLayer.getDebugQuads());
            // fond navy (piste de la jauge)
            BillboardText.rrect(solid, m, -hw - 1.4f, -h - 1.4f, hw + 1.4f, 1.4f, c,
                    comp(NAVY, 16), comp(NAVY, 8), comp(NAVY, 0), 0.92f * fade, BillboardText.Z_PANEL);
            // remplissage vert (ambre pulsant si plein), opaque, devant le fond
            float fillW = -hw + 2 * hw * Math.max(0.015f, s.shownFill);
            float r, g, b;
            if (s.full) {
                float puls = 0.75f + 0.25f * (float) Math.sin(now * 0.006);
                r = 0.95f * puls; g = 0.78f * puls; b = 0.30f * puls;
            } else {
                r = comp(GREEN, 16); g = comp(GREEN, 8); b = comp(GREEN, 0);
            }
            BillboardText.rrect(solid, m, -hw, -h, fillW, 0, c, r, g, b, 0.98f * fade, -0.15f);

            // ── PASSE 2 : textes (SEE_THROUGH), flushés et nettement devant ──
            BillboardText.flush(context.consumers());
            int argb = BillboardText.whiteAlpha(fade);
            BillboardText.draw(tr, s.label, -tr.getWidth(s.label) / 2f, -h - 13f,
                    argb, ms, context.consumers());
            BillboardText.draw(tr, s.gauge, -tr.getWidth(s.gauge) / 2f, h + 2.5f,
                    argb, ms, context.consumers());
            ms.pop();
        }
    }

    private static float comp(int argb, int shift) { return ((argb >> shift) & 0xFF) / 255f; }
}
