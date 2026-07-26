package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * COFFRES PROGRESSIFS : une seule classe paramétrée par la taille de grille.
 * Trois paliers enregistrés : soute 9×6 (54), cale 12×9 (108),
 * armateur 16×13 (208). Clic droit = ouvre, cassage = drop du contenu.
 */
public class HarborChestBlock extends BlockWithEntity {

    public final int cols;
    public final int rows;
    /** id du minerai (larimar…) si coffre-minerai rendu par BER 3D, sinon null. */
    public final String oreId;

    public HarborChestBlock(Settings settings, int cols, int rows) {
        this(settings, cols, rows, null);
    }

    public HarborChestBlock(Settings settings, int cols, int rows, String oreId) {
        super(settings);
        this.cols = cols;
        this.rows = rows;
        this.oreId = oreId;
    }

    /** vrai coffre 3D (modèle vanilla texturé minerai) rendu par un BlockEntityRenderer. */
    public boolean isOreChest() { return oreId != null; }

    @Override
    protected MapCodec<? extends BlockWithEntity> getCodec() {
        return createCodec(s -> new HarborChestBlock(s, cols, rows, oreId));
    }

    @Override
    protected BlockRenderType getRenderType(BlockState state) {
        // coffres-minerais : le modèle bloc est invisible, le BER dessine le
        // vrai coffre 3D. Les autres paliers gardent leur cube texturé.
        return isOreChest() ? BlockRenderType.INVISIBLE : BlockRenderType.MODEL;
    }

    @Override
    public <T extends BlockEntity> net.minecraft.block.entity.BlockEntityTicker<T> getTicker(
            World world, BlockState state, net.minecraft.block.entity.BlockEntityType<T> type) {
        // tick client uniquement : anime le couvercle des coffres-minerais.
        if (!world.isClient || !isOreChest()) return null;
        return validateTicker(type, gg.echelon.harbor.HarborChests.CHEST_BE,
                (w, pos, st, be) -> HarborChestBlockEntity.clientTick(w, pos, st, be));
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new HarborChestBlockEntity(pos, state);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (!world.isClient && world.getBlockEntity(pos) instanceof HarborChestBlockEntity be) {
            player.openHandledScreen(be);
        }
        return ActionResult.SUCCESS;
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState,
                                   boolean moved) {
        if (!state.isOf(newState.getBlock())) {
            if (world.getBlockEntity(pos) instanceof HarborChestBlockEntity be) {
                ItemScatterer.spawn(world, pos, be);
                world.updateComparators(pos, this);
            }
            super.onStateReplaced(state, world, pos, newState, moved);
        }
    }
}
