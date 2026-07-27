package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborRunes;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** TABLE DE RUNES — autel posable (réutilise texture vanilla améthyste/pierre,
 *  aucune texture neuve). Clic droit normal = écran (dépôt équipement + rune,
 *  fusion auto). Sneak + main vide = retire la dernière rune de l'équipement
 *  posé, contre Or. */
public class RuneTableBlock extends BlockWithEntity {

    public static final MapCodec<RuneTableBlock> CODEC = createCodec(RuneTableBlock::new);

    public RuneTableBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new RuneTableBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                   BlockEntityType<T> type) {
        if (world.isClient || type != HarborRunes.RUNE_TABLE_BE) return null;
        return (w, p, s, be) -> ((RuneTableBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof RuneTableBlockEntity be)) return ActionResult.PASS;

        if (player.isSneaking() && player.getMainHandStack().isEmpty() && player instanceof ServerPlayerEntity sp) {
            be.removeLastRune(sp);
            return ActionResult.CONSUME;
        }
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
