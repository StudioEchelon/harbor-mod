package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.client.HarborShaders;
import gg.echelon.harbor.client.HarborUi;
import gg.echelon.harbor.network.GraveMarkerPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.List;

/**
 * WAYPOINT DES TOMBES (rendu client) — pour chaque tombe du joueur (poussée par
 * {@link GraveMarkerPayload}), on affiche :
 * <ul>
 *   <li>un <b>FAISCEAU</b> vertical de lumière planté sur la tombe, visible de
 *       très loin (croix de quads additifs, façon balise) — teal pour une tombe
 *       flottante en mer, or pour un baril posé à terre ;</li>
 *   <li>un <b>MARQUEUR à l'écran</b> (boussole en haut) avec une icône ⚰ et la
 *       distance en blocs, clampé au bord quand la tombe est hors-champ.</li>
 * </ul>
 * Aucune logique : on ne fait qu'afficher l'état serveur.
 */
public final class GraveWaypointFx {

    /** liste courante des tombes du joueur (remplacée à chaque payload). */
    private static volatile List<GraveMarkerPayload.Grave> GRAVES = List.of();

    private static final int TEAL = 0x54C8E6;   // tombe flottante (mer)
    private static final int GOLD = 0xFFC85A;   // baril posé (côte)

    private GraveWaypointFx() {}

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(GraveMarkerPayload.ID,
                (payload, ctx) -> GRAVES = payload.graves());
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> GRAVES = List.of());

        ClientPerf.world("grave-beams", GraveWaypointFx::renderBeams);
        ClientPerf.hud("grave-hud", (ctx, tick) -> renderHud(ctx));
    }

    // ── FAISCEAU 3D ────────────────────────────────────────────────────
    private static void renderBeams(WorldRenderContext context) {
        List<GraveMarkerPayload.Grave> graves = GRAVES;
        if (graves.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) return;
        String dim = mc.world.getRegistryKey().getValue().toString();

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        double t = System.nanoTime() / 1e9;

        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        for (GraveMarkerPayload.Grave g : graves) {
            if (!g.dim().equals(dim)) continue;
            int color = g.floating() ? TEAL : GOLD;
            float cr = ((color >> 16) & 0xFF) / 255f;
            float cg = ((color >> 8) & 0xFF) / 255f;
            float cb = (color & 0xFF) / 255f;

            Vec3d base = new Vec3d(g.x(), g.y(), g.z());
            float pulse = 0.55f + 0.45f * (float) Math.sin(t * 2.4 + g.x() * 0.1);
            double h = 128.0;                 // hauteur du faisceau (bien au-dessus de l'horizon)
            double w = 0.32 + 0.06 * pulse;   // demi-largeur

            // deux quads croisés (X) → visible sous tous les angles, dégradé vers le haut
            beamQuad(vc, mat, base, w, 0, h, cr, cg, cb, 0.55f);
            beamQuad(vc, mat, base, 0, w, h, cr, cg, cb, 0.55f);
        }
        matrices.pop();
    }

    /** un pan vertical du faisceau, du sol vers le haut, qui s'estompe en montant. */
    private static void beamQuad(VertexConsumer vc, Matrix4f mat, Vec3d base,
                                 double wx, double wz, double h,
                                 float r, float g, float b, float aBase) {
        double x1 = base.x - wx, z1 = base.z - wz;
        double x2 = base.x + wx, z2 = base.z + wz;
        double y0 = base.y, y1 = base.y + h;
        // deux faces (recto/verso) pour n'avoir aucun trou selon l'orientation
        face(vc, mat, x1, y0, z1, x2, y0, z2, y1, r, g, b, aBase);
        face(vc, mat, x2, y0, z2, x1, y0, z1, y1, r, g, b, aBase);
    }

    private static void face(VertexConsumer vc, Matrix4f mat,
                             double ax, double ay, double az,
                             double bx, double ay2, double bz, double topY,
                             float r, float g, float b, float a) {
        // bas (a fort) → haut (transparent)
        vc.vertex(mat, (float) ax, (float) ay, (float) az).color(r, g, b, a);
        vc.vertex(mat, (float) bx, (float) ay2, (float) bz).color(r, g, b, a);
        vc.vertex(mat, (float) bx, (float) topY, (float) bz).color(r, g, b, 0f);
        vc.vertex(mat, (float) ax, (float) topY, (float) az).color(r, g, b, 0f);
    }

    // ── MARQUEUR À L'ÉCRAN (boussole) ──────────────────────────────────
    private static void renderHud(DrawContext ctx) {
        List<GraveMarkerPayload.Grave> graves = GRAVES;
        if (graves.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        String dim = mc.world.getRegistryKey().getValue().toString();

        int sw = ctx.getScaledWindowWidth();
        int cx = sw / 2;
        float half = Math.min(cx - 30, 150);   // demi-largeur de la boussole
        int top = 6;
        TextRenderer tr = mc.textRenderer;
        float px = (float) mc.player.getX(), py = (float) mc.player.getEyeY(), pz = (float) mc.player.getZ();
        float yaw = mc.player.getYaw();

        int drawn = 0;
        for (GraveMarkerPayload.Grave g : graves) {
            if (!g.dim().equals(dim) || drawn >= 3) continue;
            drawn++;
            double dx = g.x() - px, dy = g.y() - py, dz = g.z() - pz;
            int dist = (int) Math.sqrt(dx * dx + dy * dy + dz * dz);

            // relèvement par rapport à la direction du regard (0 = droit devant)
            double bearing = Math.toDegrees(Math.atan2(-dx, dz));
            float rel = MathHelper.wrapDegrees((float) bearing - yaw);
            boolean offscreen = Math.abs(rel) > 90f;
            float clamped = MathHelper.clamp(rel, -90f, 90f);
            float x = cx + clamped / 90f * half;

            int color = g.floating() ? 0xFF54C8E6 : 0xFFFFC85A;
            String icon = offscreen ? (rel < 0 ? "◄ ⚰" : "⚰ ►") : "⚰";
            Text label = HarborUi.t(icon + " " + dist + "m");
            int w = tr.getWidth(label) + 10;
            int bx = Math.round(x) - w / 2;
            bx = MathHelper.clamp(bx, 2, sw - w - 2);

            HarborShaders.shadow(ctx, bx + 1, top + 2, w, 14, 6, 4f, 0x55000000);
            HarborShaders.rrect(ctx, bx, top, w, 14, 6, 0xD00D181E);
            HarborShaders.outline(ctx, bx, top, w, 14, 6, 1f, (color & 0x00FFFFFF) | 0x66000000);
            ctx.drawText(tr, label, bx + 5, top + 3, color, false);
            top += 18;   // empile les tombes suivantes vers le bas
        }
    }
}
