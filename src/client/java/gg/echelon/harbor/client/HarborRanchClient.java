package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborRanch;
import gg.echelon.harbor.block.VivierBlockEntity;
import gg.echelon.harbor.game.Species;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.RotationAxis;

/**
 * Câblage CLIENT de la Phase 1 (ranch). Le BER du VIVIER montre 1 à 3
 * créatures qui NAGENT dans le bac — rendues comme l'item « poisson » de
 * l'espèce (façon rendu de prises du filet), donc ZÉRO entité spawnée : le
 * nombre de viviers actifs ne coûte que quelques quads par frame, cullés par
 * la distance de rendu vanilla.
 */
public final class HarborRanchClient {

    private HarborRanchClient() {}

    public static void init() {
        BlockEntityRendererFactories.register(HarborRanch.VIVIER_BE,
                ctx -> new BlockEntityRenderer<VivierBlockEntity>() {
                    @Override
                    public void render(VivierBlockEntity be, float tickDelta, MatrixStack matrices,
                                       VertexConsumerProvider consumers, int light, int overlay) {
                        if (be.isEmpty()) return;
                        Species sp = Species.byId(be.species());
                        if (sp == null) return;
                        ItemStack fish = new ItemStack(sp.renderItem());
                        int n = Math.min(VivierBlockEntity.MAX_CREATURES, be.count());
                        double t = System.nanoTime() / 1e9 + (be.getPos().asLong() % 17);

                        for (int i = 0; i < n; i++) {
                            double phase = t * 0.9 + i * 2.1;
                            // nage circulaire lente dans le bac + léger tangage vertical
                            double r = 0.26;
                            double cx = 0.5 + Math.cos(phase) * r;
                            double cz = 0.5 + Math.sin(phase) * r;
                            double cy = 0.42 + 0.06 * Math.sin(t * 1.6 + i);

                            matrices.push();
                            matrices.translate(cx, cy, cz);
                            // orientation dans le sens de la nage (tangente au cercle)
                            float yaw = (float) Math.toDegrees(-phase) + 90f;
                            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(yaw));
                            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(90f));
                            // frétillement
                            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(
                                    (float) Math.sin(t * 5 + i) * 12f));
                            matrices.scale(0.4f, 0.4f, 0.4f);
                            MinecraftClient.getInstance().getItemRenderer().renderItem(
                                    fish, ModelTransformationMode.FIXED, light, overlay,
                                    matrices, consumers, be.getWorld(), 0);
                            matrices.pop();
                        }
                    }
                });
    }
}
