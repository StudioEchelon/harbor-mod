package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;

/**
 * Bloc de lumière colorée (registre {@link gg.echelon.harbor.HarborLights}).
 * Deux saveurs :
 * <ul>
 *   <li>LAMPE : bloc plein classique (invisible = false), luminance 15.</li>
 *   <li>LUMIÈRE INVISIBLE : comme le light block vanilla — aucun modèle,
 *       pas de collision, ciblable uniquement quand on tient l'item
 *       correspondant en main (créatif).</li>
 * </ul>
 * La COULEUR n'existe pas côté texture : c'est l'aura client
 * (ColoredLightFx) qui la rend visible.
 */
public class ColoredLightBlock extends Block {

    /** couleur RGB 0xRRGGBB de l'aura. */
    public final int color;
    /** true = variante "lumière invisible". */
    public final boolean invisible;

    public ColoredLightBlock(Settings settings, int color, boolean invisible) {
        super(settings);
        this.color = color;
        this.invisible = invisible;
    }

    @Override
    protected BlockRenderType getRenderType(BlockState state) {
        return invisible ? BlockRenderType.INVISIBLE : BlockRenderType.MODEL;
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world,
                                         BlockPos pos, ShapeContext context) {
        if (!invisible) return VoxelShapes.fullCube();
        // comme le light vanilla : sélectionnable uniquement avec l'item en main
        return context.isHolding(this.asItem()) ? VoxelShapes.fullCube() : VoxelShapes.empty();
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world,
                                           BlockPos pos, ShapeContext context) {
        return invisible ? VoxelShapes.empty() : VoxelShapes.fullCube();
    }
}
