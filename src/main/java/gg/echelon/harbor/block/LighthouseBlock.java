package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * Le PHARE DÉFENSIF — tour de 4,5 blocs rendue par le BER (base maçonnerie,
 * fût, cage vitrée avec lanterne rotative). La lanterne tourne en continu ;
 * nourrie (charbon / poudre de blaze), elle VERROUILLE le mob hostile le plus
 * proche (rayon 20) et le brûle d'un rayon de lumière. Le vrai travail est dans
 * {@link LighthouseBlockEntity}. Voxel shape haute pour la collision, luminance
 * max au niveau du bloc (le phare éclaire vraiment).
 */
public class LighthouseBlock extends BlockWithEntity {

    public static final MapCodec<LighthouseBlock> CODEC = createCodec(LighthouseBlock::new);

    /** base pleine + fût 10×10 + cage 12×12 au sommet (~4,5 blocs de haut). */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(0, 0, 0, 16, 16, 16),      // base maçonnerie
            createCuboidShape(3, 16, 3, 13, 56, 13),     // fût
            createCuboidShape(2, 56, 2, 14, 72, 14));    // cage vitrée + toit

    public LighthouseBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new LighthouseBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborNewItems.LIGHTHOUSE_BE) return null;
        return (w, p, s, be) -> ((LighthouseBlockEntity) be).tickServer();
    }

    /** un item est-il du combustible de phare ? (le brut marin de la plateforme en est) */
    private static boolean isFuel(ItemStack stack) {
        return stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL) || stack.isOf(Items.BLAZE_POWDER)
                || (HarborNewItems.MARINE_OIL != null && stack.isOf(HarborNewItems.MARINE_OIL));
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof LighthouseBlockEntity be)) return ActionResult.PASS;

        var main = player.getMainHandStack();
        if (isFuel(main)) {
            int accepted = be.addFuel(main.getCount());
            if (accepted <= 0) {
                player.sendMessage(Text.literal("§7🕯 Phare plein ("
                        + LighthouseBlockEntity.FUEL_CAP + " combustibles)."), true);
                return ActionResult.CONSUME;
            }
            if (!player.isCreative()) main.decrement(accepted);
            world.playSound(null, pos, SoundEvents.ITEM_FIRECHARGE_USE,
                    SoundCategory.BLOCKS, 0.6f, 1.3f);
            player.sendMessage(Text.literal("§e🕯 §fPhare alimenté §7— §f+" + accepted
                    + " §7combustible(s) §8(" + be.fuel() + "/" + LighthouseBlockEntity.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        // main vide (ou autre item) : état courant
        String status = be.fuel() <= 0
                ? "§céteint §7(charbon / poudre de blaze)"
                : be.hasTarget() ? "§6verrouillé sur une cible §7!" : "§fen veille, lanterne allumée";
        player.sendMessage(Text.literal("§e🕯 Phare §7— combustible : §f" + be.fuel()
                + "§7/" + LighthouseBlockEntity.FUEL_CAP + " · " + status), true);
        return ActionResult.SUCCESS;
    }
}
