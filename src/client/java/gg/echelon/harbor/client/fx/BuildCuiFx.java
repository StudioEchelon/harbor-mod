package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.game.BuildTool;
import gg.echelon.harbor.network.SelectionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * CUI DE L'OUTIL DE BUILD (rendu client) — dessine la boîte de sélection 3D tant
 * que la baguette ({@link BuildTool#WAND}) est en main :
 * <ul>
 *   <li>faces LÉGÈRES translucides (cyan staff) sur le cuboïde pos1↔pos2 ;</li>
 *   <li>arêtes en fil de fer (quads croisés fins, visibles sous tous les angles) ;</li>
 *   <li>poignées cubiques distinctes : pos1 VERT, pos2 ROUGE.</li>
 * </ul>
 * L'état vient du serveur ({@link SelectionPayload}) — aucune logique ici.
 */
public final class BuildCuiFx {

    private static volatile BlockPos pos1, pos2;

    private static final float[] CYAN = rgb(0x2B5BE2);
    private static final float[] GREEN = rgb(0x5AE68C);
    private static final float[] RED = rgb(0xD64538);

    private BuildCuiFx() {}

    private static float[] rgb(int c) {
        return new float[]{((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f};
    }

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(SelectionPayload.ID, (payload, ctx) -> {
            pos1 = payload.has1() ? payload.pos1() : null;
            pos2 = payload.has2() ? payload.pos2() : null;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((h, c) -> { pos1 = null; pos2 = null; });
        ClientPerf.world("build-cui", BuildCuiFx::render);
    }

    private static boolean holdingWand(MinecraftClient mc) {
        if (mc.player == null) return false;
        return mc.player.getMainHandStack().getItem() == BuildTool.WAND
                || mc.player.getOffHandStack().getItem() == BuildTool.WAND;
    }

    private static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || !holdingWand(mc)) return;
        if (pos1 == null && pos2 == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();

        // boîte englobante de la sélection (si les deux points existent)
        if (pos1 != null && pos2 != null) {
            Box b = new Box(pos1).union(new Box(pos2));
            faces(vc, mat, b, CYAN, 0.10f);
            edges(vc, mat, b, CYAN, 0.9f);
        }
        // poignées : un cube plein autour de chaque point
        if (pos1 != null) handle(vc, mat, pos1, GREEN);
        if (pos2 != null) handle(vc, mat, pos2, RED);

        matrices.pop();
    }

    /** cube-poignée plein (léger) autour d'un bloc. */
    private static void handle(VertexConsumer vc, Matrix4f mat, BlockPos p, float[] c) {
        Box b = new Box(p).expand(0.04);
        faces(vc, mat, b, c, 0.35f);
        edges(vc, mat, b, c, 1f);
    }

    // ── faces translucides ─────────────────────────────────────────────
    private static void faces(VertexConsumer vc, Matrix4f mat, Box b, float[] c, float a) {
        float x0 = (float) b.minX, y0 = (float) b.minY, z0 = (float) b.minZ;
        float x1 = (float) b.maxX, y1 = (float) b.maxY, z1 = (float) b.maxZ;
        // bas / haut
        quad(vc, mat, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c, a);
        quad(vc, mat, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c, a);
        // nord / sud
        quad(vc, mat, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, c, a);
        quad(vc, mat, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c, a);
        // ouest / est
        quad(vc, mat, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c, a);
        quad(vc, mat, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, c, a);
    }

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float[] c, float a) {
        vc.vertex(m, ax, ay, az).color(c[0], c[1], c[2], a);
        vc.vertex(m, bx, by, bz).color(c[0], c[1], c[2], a);
        vc.vertex(m, cx, cy, cz).color(c[0], c[1], c[2], a);
        vc.vertex(m, dx, dy, dz).color(c[0], c[1], c[2], a);
    }

    // ── arêtes en fil de fer (quads croisés fins) ──────────────────────
    private static void edges(VertexConsumer vc, Matrix4f mat, Box b, float[] c, float a) {
        float x0 = (float) b.minX, y0 = (float) b.minY, z0 = (float) b.minZ;
        float x1 = (float) b.maxX, y1 = (float) b.maxY, z1 = (float) b.maxZ;
        // 4 arêtes verticales
        edgeY(vc, mat, x0, z0, y0, y1, c, a); edgeY(vc, mat, x1, z0, y0, y1, c, a);
        edgeY(vc, mat, x0, z1, y0, y1, c, a); edgeY(vc, mat, x1, z1, y0, y1, c, a);
        // 4 arêtes en X (bas + haut)
        edgeX(vc, mat, y0, z0, x0, x1, c, a); edgeX(vc, mat, y0, z1, x0, x1, c, a);
        edgeX(vc, mat, y1, z0, x0, x1, c, a); edgeX(vc, mat, y1, z1, x0, x1, c, a);
        // 4 arêtes en Z (bas + haut)
        edgeZ(vc, mat, x0, y0, z0, z1, c, a); edgeZ(vc, mat, x1, y0, z0, z1, c, a);
        edgeZ(vc, mat, x0, y1, z0, z1, c, a); edgeZ(vc, mat, x1, y1, z0, z1, c, a);
    }

    private static final float T = 0.018f;

    private static void edgeY(VertexConsumer vc, Matrix4f m, float x, float z, float ya, float yb, float[] c, float a) {
        quad(vc, m, x - T, ya, z, x + T, ya, z, x + T, yb, z, x - T, yb, z, c, a);
        quad(vc, m, x, ya, z - T, x, ya, z + T, x, yb, z + T, x, yb, z - T, c, a);
    }
    private static void edgeX(VertexConsumer vc, Matrix4f m, float y, float z, float xa, float xb, float[] c, float a) {
        quad(vc, m, xa, y - T, z, xb, y - T, z, xb, y + T, z, xa, y + T, z, c, a);
        quad(vc, m, xa, y, z - T, xb, y, z - T, xb, y, z + T, xa, y, z + T, c, a);
    }
    private static void edgeZ(VertexConsumer vc, Matrix4f m, float x, float y, float za, float zb, float[] c, float a) {
        quad(vc, m, x - T, y, za, x + T, y, za, x + T, y, zb, x - T, y, zb, c, a);
        quad(vc, m, x, y - T, za, x, y + T, za, x, y + T, zb, x, y - T, zb, c, a);
    }
}
