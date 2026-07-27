package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.LighthouseBlockEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * PHARE DÉFENSIF — le bloc de base est un MODEL classique, TOUT le reste est
 * dessiné ici en blocs vanilla ré-échelonnés (zéro texture custom, le patron
 * fournira des textures dédiées plus tard) :
 * <ul>
 *   <li>fût de maçonnerie sur 2 blocs (stone bricks + chiseled) ;</li>
 *   <li>cage vitrée au sommet, toit en dark prismarine ;</li>
 *   <li>LANTERNE ROTATIVE dedans — angle dérivé du temps du monde
 *       ({@code worldTime + tickDelta}), donc fluide et identique pour tous les
 *       clients SANS un octet de réseau ; fullbright quand le phare est nourri ;</li>
 *   <li>FAISCEAU quand une cible est verrouillée : l'id d'entité arrive par le
 *       NBT du BlockEntity, on résout {@code getEntityById} et on interpole
 *       ({@code getLerpedPos}) ; deux quads croisés blanc-doré (layer lightning,
 *       additive) + halo plus large et plus transparent.</li>
 * </ul>
 */
public class LighthouseRenderer implements BlockEntityRenderer<LighthouseBlockEntity> {

    private static final int FULLBRIGHT = 0xF000F0;

    @Override public boolean rendersOutsideBoundingBox(LighthouseBlockEntity be) { return true; }
    @Override public int getRenderDistance() { return 96; }

    @Override
    public void render(LighthouseBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        BlockRenderManager brm = MinecraftClient.getInstance().getBlockRenderManager();
        var world = be.getWorld();
        boolean lit = be.lit();

        // ── fût : 2 étages de maçonnerie rétrécis au centre ──
        renderScaled(brm, matrices, consumers, light, overlay,
                Blocks.STONE_BRICKS.getDefaultState(), 1.0, 0.625);
        renderScaled(brm, matrices, consumers, light, overlay,
                Blocks.CHISELED_STONE_BRICKS.getDefaultState(), 2.0, 0.625);

        // ── cage vitrée + toit ──
        renderScaled(brm, matrices, consumers, lit ? FULLBRIGHT : light, overlay,
                Blocks.GLASS.getDefaultState(), 3.0, 0.75);
        matrices.push();
        matrices.translate(0.5, 4.0, 0.5);
        matrices.scale(0.8f, 0.5f, 0.8f);
        matrices.translate(-0.5, 0, -0.5);
        brm.renderBlockAsEntity(Blocks.DARK_PRISMARINE.getDefaultState(),
                matrices, consumers, light, overlay);
        matrices.pop();

        // ── lanterne rotative (temps du monde → fluide sans réseau) ──
        float angle = world == null ? 0f
                : ((world.getTime() % 360000L) + tickDelta) * (lit ? 2.0f : 0.5f);
        matrices.push();
        matrices.translate(0.5, 3.5, 0.5);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(angle));
        matrices.scale(0.45f, 0.45f, 0.45f);
        matrices.translate(-0.5, -0.5, -0.5);
        brm.renderBlockAsEntity(
                lit ? Blocks.LANTERN.getDefaultState() : Blocks.IRON_BARS.getDefaultState(),
                matrices, consumers, lit ? FULLBRIGHT : light, overlay);
        matrices.pop();

        // ── faisceau : uniquement si nourri + cible verrouillée ──
        if (!lit || !be.hasTarget() || world == null) return;
        Entity e = world.getEntityById(be.targetId());
        if (!(e instanceof LivingEntity target) || !target.isAlive()) return;

        Vec3d origin = new Vec3d(be.getPos().getX() + 0.5,
                be.getPos().getY() + LighthouseBlockEntity.LANTERN_Y - 0.5,
                be.getPos().getZ() + 0.5);
        Vec3d aim = target.getLerpedPos(tickDelta).add(0, target.getHeight() * 0.5, 0);
        // coordonnées locales au bloc (l'origine du MatrixStack = coin du bloc)
        Vec3d from = new Vec3d(0.5, LighthouseBlockEntity.LANTERN_Y - 0.5, 0.5);
        Vec3d to = from.add(aim.subtract(origin));

        VertexConsumer buf = consumers.getBuffer(RenderLayer.getLightning());
        Matrix4f m = matrices.peek().getPositionMatrix();
        // cœur blanc-doré serré + halo doux
        drawBeam(buf, m, from, to, 0.10f, 255, 244, 200, 190);
        drawBeam(buf, m, from, to, 0.26f, 255, 220, 140, 55);
    }

    /** un « bloc » vanilla centré dans la colonne, à l'étage {@code y}, largeur {@code w}. */
    private static void renderScaled(BlockRenderManager brm, MatrixStack matrices,
                                     VertexConsumerProvider consumers, int light, int overlay,
                                     BlockState state, double y, double w) {
        matrices.push();
        matrices.translate(0.5, y, 0.5);
        matrices.scale((float) w, 1.0f, (float) w);
        matrices.translate(-0.5, 0, -0.5);
        brm.renderBlockAsEntity(state, matrices, consumers, light, overlay);
        matrices.pop();
    }

    /** deux quads croisés le long du rayon (dessinés recto-verso). */
    private static void drawBeam(VertexConsumer buf, Matrix4f m, Vec3d from, Vec3d to,
                                 float halfWidth, int r, int g, int b, int a) {
        Vec3d dir = to.subtract(from);
        if (dir.lengthSquared() < 1.0e-4) return;
        Vec3d n = dir.normalize();
        // deux perpendiculaires stables (croix avec l'axe le moins aligné)
        Vec3d ref = Math.abs(n.y) > 0.9 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        Vec3d p1 = n.crossProduct(ref).normalize().multiply(halfWidth);
        Vec3d p2 = n.crossProduct(p1).normalize().multiply(halfWidth);
        quad(buf, m, from, to, p1, r, g, b, a);
        quad(buf, m, from, to, p2, r, g, b, a);
    }

    private static void quad(VertexConsumer buf, Matrix4f m, Vec3d from, Vec3d to,
                             Vec3d off, int r, int g, int b, int a) {
        // recto puis verso (le layer lightning est additif, pas de z-fight visible)
        vert(buf, m, from.add(off), r, g, b, a);
        vert(buf, m, to.add(off), r, g, b, a);
        vert(buf, m, to.subtract(off), r, g, b, a);
        vert(buf, m, from.subtract(off), r, g, b, a);
        vert(buf, m, from.subtract(off), r, g, b, a);
        vert(buf, m, to.subtract(off), r, g, b, a);
        vert(buf, m, to.add(off), r, g, b, a);
        vert(buf, m, from.add(off), r, g, b, a);
    }

    private static void vert(VertexConsumer buf, Matrix4f m, Vec3d p, int r, int g, int b, int a) {
        buf.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, a);
    }
}
