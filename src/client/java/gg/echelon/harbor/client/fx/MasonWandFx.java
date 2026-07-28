package gg.echelon.harbor.client.fx;

import gg.echelon.harbor.client.ClientPerf;
import gg.echelon.harbor.game.MasonWand;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * APERÇU DE POSE DE LA BAGUETTE DU CHARPENTIER (rendu monde, client).
 *
 * <p>Tant que la baguette est en main, le joueur VOIT avant de valider :
 * <ul>
 *   <li>un <b>bloc fantôme</b> par emplacement — le vrai modèle du bloc visé,
 *       poussé dans la couche translucide via un {@link VertexConsumer} qui
 *       écrase l'alpha (le modèle garde donc sa texture) ;</li>
 *   <li>un <b>liseré</b> d'arêtes fines sur chaque emplacement (même technique
 *       que {@link BuildCuiFx} : quads croisés, visibles sous tous les angles) ;</li>
 *   <li>couleur : <b>cyan</b> = pose possible, <b>ambre</b> = au-delà du stock
 *       d'inventaire, <b>rouge</b> = mode retrait.</li>
 * </ul>
 *
 * <p>Le plan est calculé par {@link MasonWand#plan} — LA MÊME fonction que le
 * serveur exécute à la validation : l'aperçu ne peut pas mentir. Il est
 * recalculé au tick client (20 Hz), pas à la frame, et seulement si la cible /
 * le mode / la taille ont changé — zéro allocation dans la boucle de rendu.
 */
public final class MasonWandFx {

    private MasonWandFx() {}

    private static final float[] CYAN = rgb(0x2AA88C);
    private static final float[] AMBER = rgb(0xF2B33D);
    private static final float[] RED = rgb(0xD64538);

    /** plan courant (positions) + contexte, régénérés au tick. */
    private static List<BlockPos> plan = new ArrayList<>();
    private static BlockState ghostState;
    private static int mode = -1, size = -1, affordable;
    private static BlockPos lastAnchor;
    private static Direction lastFace;

    private static float[] rgb(int c) {
        return new float[]{((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f};
    }

    public static void init() {
        ClientPerf.tick("mason-wand-plan", MasonWandFx::recompute);
        ClientPerf.world("mason-wand-ghost", MasonWandFx::render);
        ClientPerf.hud("mason-wand-hud", (ctx, t) -> hud(ctx));
    }

    /** bandeau : mode · taille · nombre de blocs · coût réel en inventaire. */
    private static void hud(net.minecraft.client.gui.DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.currentScreen != null || wand(mc) == null) return;
        Text line = status();
        if (line == null) return;
        int tw = mc.textRenderer.getWidth(line) + 16;
        int x = ctx.getScaledWindowWidth() / 2 - tw / 2, y = ctx.getScaledWindowHeight() - 74;
        ctx.fill(x, y, x + tw, y + 15, 0xB00D181E);
        ctx.fill(x, y, x + tw, y + 1, 0xFF2AA88C);
        ctx.drawText(mc.textRenderer, line, x + 8, y + 4, 0xFFF2E9DA, false);
    }

    /** la baguette tenue, ou null. */
    private static ItemStack wand(MinecraftClient mc) {
        if (mc.player == null) return null;
        if (mc.player.getMainHandStack().getItem() == MasonWand.WAND) return mc.player.getMainHandStack();
        if (mc.player.getOffHandStack().getItem() == MasonWand.WAND) return mc.player.getOffHandStack();
        return null;
    }

    // ── calcul du plan (20 Hz) ─────────────────────────────────────────
    private static void recompute(MinecraftClient mc) {
        ItemStack st = wand(mc);
        if (st == null || mc.world == null || mc.player == null) {
            if (!plan.isEmpty()) plan = new ArrayList<>();
            ghostState = null;
            return;
        }
        HitResult hr = mc.crosshairTarget;
        if (!(hr instanceof BlockHitResult bhr) || hr.getType() != HitResult.Type.BLOCK) {
            if (!plan.isEmpty()) plan = new ArrayList<>();
            ghostState = null;
            return;
        }
        int m = MasonWand.mode(st), s = MasonWand.size(st);
        BlockPos anchor = bhr.getBlockPos();
        Direction face = bhr.getSide();
        boolean same = anchor.equals(lastAnchor) && face == lastFace && m == mode && s == size;
        lastAnchor = anchor;
        lastFace = face;
        mode = m;
        size = s;

        BlockState base = mc.world.getBlockState(anchor);
        ghostState = m == MasonWand.MODE_REMOVE ? null : base;
        // le stock D'INVENTAIRE conditionne la teinte : le joueur voit tout de
        // suite combien de blocs partiront réellement
        affordable = mc.player.isCreative() ? MasonWand.MAX_BLOCKS : count(mc, base.getBlock());
        if (same && !plan.isEmpty()) return;
        plan = MasonWand.plan(mc.world, mc.player, anchor, face, m, s);
    }

    private static int count(MinecraftClient mc, Block block) {
        var item = block.asItem();
        int n = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            ItemStack s = mc.player.getInventory().getStack(i);
            if (s.getItem() == item) n += s.getCount();
        }
        return n;
    }

    /** le libellé HUD que {@code MasonWandHud} affiche (mode · taille · coût). */
    public static Text status() {
        if (plan.isEmpty()) return null;
        return Text.translatable("harbor.wand.hud",
                Text.translatable(MasonWand.modeKey(mode)), size, plan.size(),
                mode == MasonWand.MODE_REMOVE ? plan.size() : Math.min(plan.size(), affordable));
    }

    // ── rendu ──────────────────────────────────────────────────────────
    private static void render(net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || plan.isEmpty()) return;
        if (wand(mc) == null) return;

        MatrixStack matrices = context.matrixStack();
        Vec3d cam = context.camera().getPos();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);

        // ── 1) blocs fantômes : vrai modèle, alpha écrasé ───────────────
        if (ghostState != null && !ghostState.isAir()) {
            VertexConsumer raw = context.consumers().getBuffer(RenderLayer.getTranslucent());
            GhostConsumer wrapped = new GhostConsumer(raw, 110);
            VertexConsumerProvider ghost = layer -> wrapped;   // une seule alloc / frame
            int placeable = Math.min(plan.size(), affordable);
            for (int i = 0; i < plan.size(); i++) {
                if (i >= placeable) break;   // au-delà du stock : liseré seul
                BlockPos p = plan.get(i);
                matrices.push();
                matrices.translate(p.getX(), p.getY(), p.getZ());
                mc.getBlockRenderManager().renderBlockAsEntity(ghostState, matrices, ghost,
                        WorldRenderer.getLightmapCoordinates(mc.world, p), 0);
                matrices.pop();
            }
        }

        // ── 2) liseré : arêtes fines sur chaque emplacement ─────────────
        VertexConsumer vc = context.consumers().getBuffer(RenderLayer.getLightning());
        Matrix4f mat = matrices.peek().getPositionMatrix();
        for (int i = 0; i < plan.size(); i++) {
            BlockPos p = plan.get(i);
            float[] col = mode == MasonWand.MODE_REMOVE ? RED : (i < affordable ? CYAN : AMBER);
            Box b = new Box(p).expand(0.002);
            edges(vc, mat, b, col, 0.95f);
            if (mode == MasonWand.MODE_REMOVE) faces(vc, mat, b, col, 0.16f);
        }
        matrices.pop();
    }

    // ══════════════════════════════════════════════════════════════════
    // consommateur « fantôme » : délègue tout, sauf l'alpha des sommets
    // ══════════════════════════════════════════════════════════════════
    private record GhostConsumer(VertexConsumer delegate, int alpha) implements VertexConsumer {
        @Override public VertexConsumer vertex(float x, float y, float z) { delegate.vertex(x, y, z); return this; }
        @Override public VertexConsumer color(int r, int g, int b, int a) { delegate.color(r, g, b, alpha); return this; }
        @Override public VertexConsumer texture(float u, float v) { delegate.texture(u, v); return this; }
        @Override public VertexConsumer overlay(int u, int v) { delegate.overlay(u, v); return this; }
        @Override public VertexConsumer light(int u, int v) { delegate.light(u, v); return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { delegate.normal(x, y, z); return this; }
    }

    // ══════════════════════════════════════════════════════════════════
    // primitives (mêmes conventions que BuildCuiFx : quads croisés fins)
    // ══════════════════════════════════════════════════════════════════
    private static final float T = 0.012f;

    private static void faces(VertexConsumer vc, Matrix4f mat, Box b, float[] c, float a) {
        float x0 = (float) b.minX, y0 = (float) b.minY, z0 = (float) b.minZ;
        float x1 = (float) b.maxX, y1 = (float) b.maxY, z1 = (float) b.maxZ;
        quad(vc, mat, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c, a);
        quad(vc, mat, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, c, a);
        quad(vc, mat, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0, c, a);
        quad(vc, mat, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c, a);
        quad(vc, mat, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c, a);
        quad(vc, mat, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1, c, a);
    }

    private static void edges(VertexConsumer vc, Matrix4f mat, Box b, float[] c, float a) {
        float x0 = (float) b.minX, y0 = (float) b.minY, z0 = (float) b.minZ;
        float x1 = (float) b.maxX, y1 = (float) b.maxY, z1 = (float) b.maxZ;
        edgeY(vc, mat, x0, z0, y0, y1, c, a); edgeY(vc, mat, x1, z0, y0, y1, c, a);
        edgeY(vc, mat, x0, z1, y0, y1, c, a); edgeY(vc, mat, x1, z1, y0, y1, c, a);
        edgeX(vc, mat, y0, z0, x0, x1, c, a); edgeX(vc, mat, y0, z1, x0, x1, c, a);
        edgeX(vc, mat, y1, z0, x0, x1, c, a); edgeX(vc, mat, y1, z1, x0, x1, c, a);
        edgeZ(vc, mat, x0, y0, z0, z1, c, a); edgeZ(vc, mat, x1, y0, z0, z1, c, a);
        edgeZ(vc, mat, x0, y1, z0, z1, c, a); edgeZ(vc, mat, x1, y1, z0, z1, c, a);
    }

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

    private static void quad(VertexConsumer vc, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float[] c, float a) {
        vc.vertex(m, ax, ay, az).color(c[0], c[1], c[2], a);
        vc.vertex(m, bx, by, bz).color(c[0], c[1], c[2], a);
        vc.vertex(m, cx, cy, cz).color(c[0], c[1], c[2], a);
        vc.vertex(m, dx, dy, dz).color(c[0], c[1], c[2], a);
    }
}
