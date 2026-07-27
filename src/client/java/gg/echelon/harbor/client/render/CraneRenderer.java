package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.CraneBlockEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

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
    }

    /** interpolation d'angle par le plus court chemin. */
    private static float lerpAngle(float from, float to, float t) {
        return from + MathHelper.wrapDegrees(to - from) * t;
    }

    @Override
    public int getRenderDistance() { return 96; }
}
