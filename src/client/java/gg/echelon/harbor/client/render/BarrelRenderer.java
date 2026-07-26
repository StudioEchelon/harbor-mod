package gg.echelon.harbor.client.render;

import gg.echelon.harbor.block.ExplosiveBarrelBlockEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;

/** Baril de poudre : mesh Meshy posé au centre du bloc, yaw stable par position. */
public class BarrelRenderer implements BlockEntityRenderer<ExplosiveBarrelBlockEntity> {

    public static final float[][] MESH = MeshRenderer.load("powder_barrel");
    public static final Identifier TEX = Identifier.of("harbor", "textures/item/powder_barrel_palette.png");

    @Override
    public void render(ExplosiveBarrelBlockEntity be, float tickDelta, MatrixStack matrices,
                       VertexConsumerProvider consumers, int light, int overlay) {
        matrices.push();
        matrices.translate(0.5f, 0f, 0.5f);
        // orientation pseudo-aléatoire stable : casse la répétition quand il y en a plusieurs
        long h = be.getPos().asLong() * 0x9E3779B97F4A7C15L;
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((h >> 16) % 360));

        boolean primed = be.fuse >= 0;
        if (primed) {
            // mèche allumée : tremblement frénétique + gonflement + flash blanc TNT
            double t = System.nanoTime() / 1e9;
            matrices.translate(Math.sin(t * 55) * 0.035f, 0, Math.cos(t * 47) * 0.035f);
            float puff = 1f + 0.06f * (float) Math.abs(Math.sin(t * 14));
            matrices.scale(puff, 1f / puff * puff, puff);
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees((float) Math.sin(t * 40) * 4f));
        }
        boolean flash = primed && (System.nanoTime() / 120_000_000L) % 2 == 0;
        MeshRenderer.renderRaw(matrices, consumers, light, MESH, TEX, flash);
        matrices.pop();
    }
}
