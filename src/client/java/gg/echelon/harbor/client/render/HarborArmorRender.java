package gg.echelon.harbor.client.render;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborArmor;
import gg.echelon.harbor.HarborBlocks;
import net.fabricmc.fabric.api.client.rendering.v1.ArmorRenderer;
import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.ModelData;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.model.ModelPartBuilder;
import net.minecraft.client.model.ModelTransform;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Rendu 3D custom des armures Harbor : chaque set a sa silhouette
 * (épaulettes, carapace, casque bulle…) construite en cubes stylés —
 * pas d'OBJ, tout en ModelPartBuilder. Texture aplat par set dans
 * textures/entity/armor/&lt;set&gt;.png.
 */
public final class HarborArmorRender {

    /** deux modèles par set : externe (casque/torse/bottes) et interne (jambières). */
    private record SetModels(BipedEntityModel<LivingEntity> outer, BipedEntityModel<LivingEntity> inner) {}

    private static final Map<String, SetModels> MODELS = new HashMap<>();

    private HarborArmorRender() {}

    public static void init() {
        reg("sailcloth", HarborArmor.SAILCLOTH_SET);
        reg("sharkskin", HarborArmor.SHARKSKIN_SET);
        reg("lanternscale", HarborArmor.LANTERNSCALE_SET);
        reg("coral", HarborArmor.CORAL_SET);
        reg("turtleshell", HarborArmor.TURTLESHELL_SET);
        reg("abyssbone", HarborArmor.ABYSSBONE_SET);
        reg("bronze", HarborArmor.BRONZE_SET);
        reg("krakenplate", HarborArmor.KRAKENPLATE_SET);
        reg("captain", HarborArmor.CAPTAIN_SET);
        reg("wetsuit", HarborArmor.WETSUIT_SET);
        // Panoplie du Mécène (récompense du lucky block Nitro) — même famille
        // de rendu que les autres sets, silhouette « diadème + épaulettes ».
        reg(gg.echelon.harbor.HarborNitro.MECENE_SET_ID, gg.echelon.harbor.HarborNitro.MECENE_SET);
        reg("zircon", new net.minecraft.item.Item[]{HarborBlocks.ZIRCON_HELMET,
                HarborBlocks.ZIRCON_CHESTPLATE, HarborBlocks.ZIRCON_LEGGINGS, HarborBlocks.ZIRCON_BOOTS});
    }

    private static void reg(String set, net.minecraft.item.Item[] pieces) {
        // Une panoplie dont le système serveur est désactivé (ex. HarborNitro
        // à l'ouverture du 02/08) arrive ici à null : Fabric lève alors un NPE
        // dans l'entrypoint client et LE JEU NE DÉMARRE PLUS. On saute la
        // panoplie absente au lieu de tomber — même principe que le garde-fou
        // des récepteurs réseau dans HarborClient.
        if (set == null || pieces == null || pieces.length == 0) {
            Harbor.LOGGER.warn("Harbor — panoplie « {} » ignorée (système désactivé).", set);
            return;
        }
        for (net.minecraft.item.Item piece : pieces) {
            if (piece == null) {
                Harbor.LOGGER.warn("Harbor — panoplie « {} » incomplète, ignorée.", set);
                return;
            }
        }
        MODELS.put(set, new SetModels(
                new BipedEntityModel<>(build(set, 0.7f).createModel()),
                new BipedEntityModel<>(build(set, 0.35f).createModel())));
        Identifier tex = Identifier.of(Harbor.MOD_ID, "textures/entity/armor/" + set + ".png");
        ArmorRenderer renderer = (MatrixStack matrices, VertexConsumerProvider vc, ItemStack stack,
                                  LivingEntity entity, EquipmentSlot slot, int light,
                                  BipedEntityModel<LivingEntity> ctx) -> {
            SetModels m = MODELS.get(set);
            BipedEntityModel<LivingEntity> model = slot == EquipmentSlot.LEGS ? m.inner() : m.outer();
            ctx.copyBipedStateTo(model);
            setVisible(model, slot);
            ArmorRenderer.renderPart(matrices, vc, light, stack, model, tex);
        };
        ArmorRenderer.register(renderer, pieces);
    }

    /** n'affiche que les parties de la pièce portée. */
    private static void setVisible(BipedEntityModel<LivingEntity> model, EquipmentSlot slot) {
        model.setVisible(false);
        switch (slot) {
            case HEAD -> { model.head.visible = true; model.hat.visible = false; }
            case CHEST -> { model.body.visible = true; model.leftArm.visible = true; model.rightArm.visible = true; }
            case LEGS -> { model.body.visible = true; model.leftLeg.visible = true; model.rightLeg.visible = true; }
            case FEET -> { model.leftLeg.visible = true; model.rightLeg.visible = true; }
            default -> {}
        }
    }

    // ── construction des silhouettes par set ──────────────────────────

    private static TexturedModelData build(String set, float e) {
        ModelData data = BipedEntityModel.getModelData(new Dilation(e), 0f);
        var root = data.getRoot();
        var head = root.getChild("head");
        var body = root.getChild("body");
        var rArm = root.getChild("right_arm");
        var lArm = root.getChild("left_arm");

        switch (set) {
            case "sailcloth" -> {
                // capuche de toile : pointe souple au sommet
                head.addChild("hood", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-1.5f, -11.5f, -1.5f, 3, 3, 3), ModelTransform.NONE);
            }
            case "sharkskin" -> {
                // aileron dorsal sur le casque + petit aileron dans le dos
                head.addChild("fin", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-0.5f, -12.5f, -2f, 1, 4, 5), ModelTransform.NONE);
                body.addChild("backfin", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-0.5f, 2f, 2f + e, 1, 5, 2), ModelTransform.NONE);
            }
            case "lanternscale" -> {
                // antenne de baudroie avec lanterne au bout
                head.addChild("stalk", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-0.5f, -13f, -0.5f, 1, 5, 1), ModelTransform.NONE);
                head.addChild("bulb", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-1f, -15f, -1f, 2, 2, 2), ModelTransform.NONE);
            }
            case "coral" -> {
                // pointes de corail sur le crâne et les épaules
                head.addChild("spike1", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-3f, -11f, -1f, 2, 3, 2), ModelTransform.NONE);
                head.addChild("spike2", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(1f, -12f, 0f, 2, 4, 2), ModelTransform.NONE);
                rArm.addChild("spike", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-3.5f, -4f, -1f, 2, 2, 2), ModelTransform.NONE);
                lArm.addChild("spike", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(1.5f, -4f, -1f, 2, 2, 2), ModelTransform.NONE);
            }
            case "turtleshell" -> {
                // carapace bombée dans le dos + casque écaille
                body.addChild("shell", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-4.5f, 0.5f, 2f + e, 9, 11, 3), ModelTransform.NONE);
                head.addChild("crest", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-2.5f, -10f, -2.5f, 5, 1, 5), ModelTransform.NONE);
            }
            case "abyssbone" -> {
                // cornes d'os + côtes saillantes sur le torse
                head.addChild("horn_r", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-4.5f, -11f, -1f, 1, 4, 1), ModelTransform.NONE);
                head.addChild("horn_l", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(3.5f, -11f, -1f, 1, 4, 1), ModelTransform.NONE);
                body.addChild("ribs", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-3.5f, 2f, -2.5f - e, 7, 6, 1), ModelTransform.NONE);
            }
            case "bronze" -> {
                // pauldrons massifs de métal repêché
                rArm.addChild("pauldron", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-4f, -3.5f, -3f, 5, 4, 6), ModelTransform.NONE);
                lArm.addChild("pauldron", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-1f, -3.5f, -3f, 5, 4, 6), ModelTransform.NONE);
                head.addChild("crest", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-0.5f, -12f, -4f, 1, 3, 8), ModelTransform.NONE);
            }
            case "zircon" -> {
                // cristaux taillés sur le casque et les épaules
                head.addChild("crystal", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-1f, -12.5f, -1f, 2, 4, 2), ModelTransform.NONE);
                rArm.addChild("shard", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-3.5f, -4f, -0.5f, 1, 3, 1), ModelTransform.NONE);
                lArm.addChild("shard", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(2.5f, -4f, -0.5f, 1, 3, 1), ModelTransform.NONE);
            }
            case "krakenplate" -> {
                // tentacules d'épaule + plaque frontale
                rArm.addChild("tentacle", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-3.5f, -3f, -1f, 2, 7, 2), ModelTransform.NONE);
                lArm.addChild("tentacle", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(1.5f, -3f, -1f, 2, 7, 2), ModelTransform.NONE);
                head.addChild("plate", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-3f, -9.5f, -5f, 6, 3, 1), ModelTransform.NONE);
            }
            case "captain" -> {
                // tricorne large + épaulettes d'apparat
                head.addChild("brim", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-5.5f, -8.8f, -5.5f, 11, 1, 11), ModelTransform.NONE);
                head.addChild("crown", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-3.5f, -11.8f, -3.5f, 7, 3, 7), ModelTransform.NONE);
                rArm.addChild("epaulette", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-4f, -3f, -2.5f, 5, 2, 5), ModelTransform.NONE);
                lArm.addChild("epaulette", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-1f, -3f, -2.5f, 5, 2, 5), ModelTransform.NONE);
            }
            case "mecene" -> {
                // diadème surélevé + épaulettes fines : la silhouette du
                // bienfaiteur, reconnaissable de loin sans être encombrante
                head.addChild("diadem", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-4.5f, -9.6f, -4.5f, 9, 1, 9), ModelTransform.NONE);
                head.addChild("spire", ModelPartBuilder.create().uv(0, 32)
                        .cuboid(-1f, -12.6f, -1f, 2, 3, 2), ModelTransform.NONE);
                rArm.addChild("epaulette", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-4f, -3.2f, -2.5f, 4, 2, 5), ModelTransform.NONE);
                lArm.addChild("epaulette", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(0f, -3.2f, -2.5f, 4, 2, 5), ModelTransform.NONE);
            }
            case "wetsuit" -> {
                // casque bulle + bouteille d'air dans le dos
                head.addChild("bubble", ModelPartBuilder.create().uv(32, 32)
                        .cuboid(-4f, -8f, -4f, 8, 8, 8, new Dilation(1.6f)), ModelTransform.NONE);
                body.addChild("tank", ModelPartBuilder.create().uv(16, 32)
                        .cuboid(-2f, 1f, 2f + e, 4, 8, 3), ModelTransform.NONE);
            }
            default -> {}
        }
        return TexturedModelData.of(data, 64, 64);
    }
}
