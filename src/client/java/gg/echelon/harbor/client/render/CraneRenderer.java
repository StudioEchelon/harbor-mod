package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.CraneBlockEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.world.World;
import org.joml.Matrix4f;

/**
 * GRUE DE RÉCUPÉRATION — tout ce qui dépasse du bloc maître est dessiné ici :
 * mât (~4 blocs), bras horizontal, câble et crochet. Zéro texture dédiée :
 * on rend des blockstates VANILLA (rondin de chêne noir écorcé, planches,
 * chaîne, enclume) mis à l'échelle via renderBlockAsEntity — le patron
 * fournira des textures dédiées plus tard.
 *
 * Animation 100% client, interpolée depuis les bornes synchronisées par le
 * BlockEntity (targetYaw + fenêtre [animStart, animStart+animLen]) :
 * 0→30 % le bras pivote vers la cible, 30→60 % le crochet descend,
 * 60→100 % il remonte. Au repos, câble court sous la pointe du bras.
 */
public class CraneRenderer implements BlockEntityRenderer<CraneBlockEntity> {

    private static final BlockState MAST  = Blocks.STRIPPED_DARK_OAK_LOG.getDefaultState();
    private static final BlockState BEAM  = Blocks.DARK_OAK_PLANKS.getDefaultState();
    private static final BlockState CABLE = Blocks.CHAIN.getDefaultState();
    private static final BlockState HOOK  = Blocks.ANVIL.getDefaultState();

    /** hauteur du pivot du bras au-dessus de la base du bloc. */
    private static final float ARM_Y = 4.3f;
    /** portée visuelle du bras depuis le mât. */
    private static final float ARM_REACH = 2.6f;
    /** longueur de câble au repos. */
    private static final float CABLE_REST = 1.2f;

    /**
     * INDISPENSABLE : mât, bras et crochet sortent largement du cube du bloc.
     * Sans ça le BER est culé dès que la base sort du frustum — la grue
     * disparaissait quand on levait les yeux vers son bras.
     */
    @Override public boolean rendersOutsideBoundingBox(CraneBlockEntity be) { return true; }

    @Override
    public void render(CraneBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        var world = be.getWorld();
        var brm = MinecraftClient.getInstance().getBlockRenderManager();

        // ── progression d'animation (temps monde partagé serveur/client) ──
        float yaw = be.restYaw();
        float cable = CABLE_REST;
        if (world != null && be.animStart() >= 0 && be.animLen() > 0) {
            float p = MathHelper.clamp(
                    (world.getTime() + tickDelta - be.animStart()) / (float) be.animLen(), 0f, 1f);
            // longueur de descente : de la pointe du bras jusqu'à la cible
            float drop = MathHelper.clamp(
                    (float) (be.getPos().getY() + ARM_Y - 0.2f - be.targetY()), 1.5f, 9f);
            float turn = MathHelper.clamp(p / 0.3f, 0f, 1f);
            yaw = lerpAngle(be.restYaw(), be.animYaw(), turn);
            if (p < 0.3f) {
                cable = CABLE_REST;
            } else if (p < 0.6f) {                       // descente
                cable = MathHelper.lerp((p - 0.3f) / 0.3f, CABLE_REST, drop);
            } else {                                     // remontée (avec la prise)
                cable = MathHelper.lerp((p - 0.6f) / 0.4f, drop, CABLE_REST);
            }
        }

        // ── mât : 4 segments de rondin fins au-dessus de la base ──────────
        for (int y = 1; y <= 4; y++) {
            matrices.push();
            matrices.translate(0.5f, y, 0.5f);
            matrices.scale(0.42f, 1.0f, 0.42f);
            matrices.translate(-0.5f, 0f, -0.5f);
            brm.renderBlockAsEntity(MAST, matrices, consumers, light, overlay);
            matrices.pop();
        }

        // ── tout ce qui tourne avec le bras ───────────────────────────────
        matrices.push();
        matrices.translate(0.5f, ARM_Y, 0.5f);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
        // yaw=0 → bras vers +Z (atan2(dx,dz) côté serveur)

        // bras : poutre de planches, du contrepoids (-0.8) à la pointe (+ARM_REACH)
        matrices.push();
        matrices.translate(0f, 0.05f, (ARM_REACH - 0.8f) / 2f);
        matrices.scale(0.34f, 0.34f, ARM_REACH + 0.8f);
        matrices.translate(-0.5f, -0.5f, -0.5f);
        brm.renderBlockAsEntity(BEAM, matrices, consumers, light, overlay);
        matrices.pop();

        // contrepoids : petit cube de planches à l'arrière
        matrices.push();
        matrices.translate(0f, -0.05f, -0.75f);
        matrices.scale(0.5f, 0.5f, 0.5f);
        matrices.translate(-0.5f, -0.5f, -0.5f);
        brm.renderBlockAsEntity(BEAM, matrices, consumers, light, overlay);
        matrices.pop();

        // câble : chaîne étirée depuis la pointe du bras
        matrices.push();
        matrices.translate(0f, -0.12f - cable, ARM_REACH);
        matrices.scale(1f, cable, 1f);
        matrices.translate(-0.5f, 0f, -0.5f);
        brm.renderBlockAsEntity(CABLE, matrices, consumers, light, overlay);
        matrices.pop();

        // crochet : petite enclume au bout du câble
        matrices.push();
        matrices.translate(0f, -0.12f - cable - 0.28f, ARM_REACH);
        matrices.scale(0.3f, 0.3f, 0.3f);
        matrices.translate(-0.5f, 0f, -0.5f);
        brm.renderBlockAsEntity(HOOK, matrices, consumers, light, overlay);
        matrices.pop();

        matrices.pop();

        // ── ZONE DE RÉCUPÉRATION : anneau lumineux au ras de l'eau ────────
        renderZone(be, world, matrices, consumers);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  ZONE DE RÉCUPÉRATION
    //  Un anneau additif (layer « lightning » : pas de texture, pas de
    //  lumière, pas d'écriture de profondeur) posé sur la surface de l'eau,
    //  au rayon EXACT du cylindre de scan serveur (CraneBlockEntity.RADIUS).
    //  On lit le rayon depuis la constante partagée : impossible que le
    //  visuel mente sur la portée réelle.
    //  Couleur = état : cyan = alimentée · ambre = veilleuse · rouge = pleine.
    // ═══════════════════════════════════════════════════════════════════

    /** distance de caméra au-delà de laquelle on ne dessine plus l'anneau. */
    private static final double ZONE_VIEW = 56.0;
    /** segments du cercle (72 = 5° — parfaitement lisse, ~144 quads). */
    private static final int SEGMENTS = 72;
    /** largeur de la bande au sol. */
    private static final float BAND = 0.45f;
    /** hauteur du liseré vertical (lisible depuis le pont, pas seulement d'en haut). */
    private static final float WALL = 0.7f;

    private void renderZone(CraneBlockEntity be, World world,
                            MatrixStack matrices, VertexConsumerProvider consumers) {
        if (world == null) return;
        var cam = MinecraftClient.getInstance().gameRenderer.getCamera();
        if (cam == null) return;
        BlockPos pos = be.getPos();
        double dx = cam.getPos().x - (pos.getX() + 0.5);
        double dz = cam.getPos().z - (pos.getZ() + 0.5);
        if (dx * dx + dz * dz > ZONE_VIEW * ZONE_VIEW) return;

        float ringY = surfaceY(be, world);

        // couleur d'état + respiration lente (horloge RÉELLE : fluide même si
        // le temps du monde est figé dans les mondes-radeau Fantasy)
        int r, g, b;
        if (be.isFull())        { r = 255; g = 80;  b = 70;  }
        else if (be.fuel() > 0) { r = 90;  g = 225; b = 255; }
        else                    { r = 255; g = 180; b = 70;  }
        float breathe = 0.75f + 0.25f * MathHelper.sin(
                (Util.getMeasuringTimeMs() % 4000L) * (float) (Math.PI * 2 / 4000.0));
        // un débris repéré dans la zone = anneau plus franc
        float gain = be.seen() > 0 ? 1.0f : 0.7f;
        int aBand = (int) (150 * breathe * gain);
        int aWall = (int) (70 * breathe * gain);

        float rad = CraneBlockEntity.RADIUS;
        VertexConsumer buf = consumers.getBuffer(RenderLayer.getLightning());
        Matrix4f m = matrices.peek().getPositionMatrix();

        for (int i = 0; i < SEGMENTS; i++) {
            double a0 = Math.PI * 2 * i / SEGMENTS, a1 = Math.PI * 2 * (i + 1) / SEGMENTS;
            float s0 = (float) Math.sin(a0), c0 = (float) Math.cos(a0);
            float s1 = (float) Math.sin(a1), c1 = (float) Math.cos(a1);

            // bande horizontale (annulus) — recto/verso, le layer est additif
            float ix0 = 0.5f + s0 * (rad - BAND), iz0 = 0.5f + c0 * (rad - BAND);
            float ix1 = 0.5f + s1 * (rad - BAND), iz1 = 0.5f + c1 * (rad - BAND);
            float ox0 = 0.5f + s0 * rad,          oz0 = 0.5f + c0 * rad;
            float ox1 = 0.5f + s1 * rad,          oz1 = 0.5f + c1 * rad;
            quad(buf, m, ix0, ringY, iz0, ix1, ringY, iz1, ox1, ringY, oz1, ox0, ringY, oz0,
                    r, g, b, aBand);
            quad(buf, m, ox0, ringY, oz0, ox1, ringY, oz1, ix1, ringY, iz1, ix0, ringY, iz0,
                    r, g, b, aBand);

            // liseré vertical qui s'éteint vers le haut (deux quads, recto/verso)
            quadFade(buf, m, ox0, oz0, ox1, oz1, ringY, ringY + WALL, r, g, b, aWall);
            quadFade(buf, m, ox1, oz1, ox0, oz0, ringY, ringY + WALL, r, g, b, aWall);
        }

        // ── quelques particules sur le cercle : garantit la lisibilité même
        //    si le joueur regarde l'anneau par la tranche. 8 par seconde et
        //    par grue — négligeable, très loin d'un mur de particules.
        long t = world.getTime();
        if (t % 5 == 0 && be.clientRingTick != t) {
            be.clientRingTick = t;
            double base = (t % 400L) * (Math.PI * 2 / 400.0);
            double wy = pos.getY() + ringY + 0.05;
            for (int k = 0; k < 2; k++) {
                double a = base + Math.PI * k;
                world.addParticle(ParticleTypes.END_ROD,
                        pos.getX() + 0.5 + Math.sin(a) * rad, wy,
                        pos.getZ() + 0.5 + Math.cos(a) * rad, 0, 0, 0);
            }
        }
    }

    /**
     * Hauteur LOCALE (relative à la base du bloc) de la surface d'eau sous la
     * grue. Le pont d'un radeau est 2 blocs au-dessus de l'eau
     * ({@code Rafts.createAndSend}) : sans cette sonde l'anneau flotterait en
     * l'air. Résultat mis en cache 2 s par grue — zéro coût par frame.
     */
    private static float surfaceY(CraneBlockEntity be, World world) {
        long now = world.getTime();
        if (be.clientSurfaceDy != Integer.MIN_VALUE && now - be.clientSurfaceAt < 40
                && now >= be.clientSurfaceAt) {
            return be.clientSurfaceDy == 0 ? 0.05f : -be.clientSurfaceDy + 0.92f;
        }
        int found = 0;
        BlockPos pos = be.getPos();
        for (int dy = 1; dy <= 12; dy++) {
            BlockPos p = pos.down(dy);
            if (!world.getFluidState(p).isEmpty()) { found = dy; break; }
            if (world.getBlockState(p).isOpaqueFullCube(world, p)) break;   // sol sec : on s'arrête
        }
        be.clientSurfaceDy = found;
        be.clientSurfaceAt = now;
        return found == 0 ? 0.05f : -found + 0.92f;
    }

    /** quad plat monochrome (layer lightning = POSITION_COLOR). */
    private static void quad(VertexConsumer buf, Matrix4f m,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             int r, int g, int b, int a) {
        buf.vertex(m, ax, ay, az).color(r, g, b, a);
        buf.vertex(m, bx, by, bz).color(r, g, b, a);
        buf.vertex(m, cx, cy, cz).color(r, g, b, a);
        buf.vertex(m, dx, dy, dz).color(r, g, b, a);
    }

    /** quad vertical (x0,z0)→(x1,z1) de {@code y0} à {@code top}, transparent en haut. */
    private static void quadFade(VertexConsumer buf, Matrix4f m,
                                 float x0, float z0, float x1, float z1,
                                 float y0, float top, int r, int g, int b, int a) {
        buf.vertex(m, x0, y0, z0).color(r, g, b, a);
        buf.vertex(m, x1, y0, z1).color(r, g, b, a);
        buf.vertex(m, x1, top, z1).color(r, g, b, 0);
        buf.vertex(m, x0, top, z0).color(r, g, b, 0);
    }

    /** interpolation d'angle par le plus court chemin. */
    private static float lerpAngle(float from, float to, float t) {
        return from + MathHelper.wrapDegrees(to - from) * t;
    }

    @Override
    public int getRenderDistance() { return 96; }
}
