package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborAgriculture;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * TOTEM DE CROISSANCE — la stèle d'échelonium du potager. Posée, elle pousse
 * PASSIVEMENT toutes les plantes du rayon
 * {@value GrowthTotemBlockEntity#RADIUS} blocs, sans carburant et sans clic :
 * le vrai travail (et les garde-fous de perf) sont dans
 * {@link GrowthTotemBlockEntity}.
 *
 * <p>Clic droit main vide : état (nombre de plantes poussées depuis la pose).</p>
 */
public class GrowthTotemBlock extends BlockWithEntity {

    public static final MapCodec<GrowthTotemBlock> CODEC = createCodec(GrowthTotemBlock::new);

    /** socle large + fût étroit + cristal — colle au modèle JSON. */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(2, 0, 2, 14, 3, 14),
            createCuboidShape(4, 3, 4, 12, 13, 12),
            createCuboidShape(5, 13, 5, 11, 16, 11));

    public GrowthTotemBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new GrowthTotemBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (world.isClient || type != HarborAgriculture.GROWTH_TOTEM_BE) return null;
        return (w, p, s, be) -> ((GrowthTotemBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof GrowthTotemBlockEntity be)) return ActionResult.PASS;
        player.sendMessage(Text.literal("§a🌱 Totem de croissance §7— rayon §f"
                + GrowthTotemBlockEntity.RADIUS + " §7blocs · §a" + be.grownTotal()
                + " §7pousse(s) provoquée(s)"), true);
        return ActionResult.SUCCESS;
    }
}
