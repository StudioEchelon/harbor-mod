package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * Crate à clé : posée au spawn par un admin. Clic droit avec une clé →
 * consomme la clé et lance la roulette (tirage serveur, anim côté client).
 */
public class CrateBlock extends BlockWithEntity {

    public static final MapCodec<CrateBlock> CODEC = createCodec(CrateBlock::new);

    // hitbox de coffre. Insérée des bords (1..15) pour que la forme d'occlusion
    // (getCullingShape défaut = getOutlineShape) ne couvre JAMAIS entièrement une
    // face voisine → les voisins ne se cullent pas → plus de « trou transparent »
    // sous/autour du mesh INVISIBLE. Même mécanisme que le baril de poudre.
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 14, 15);

    public CrateBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }

    // rendu confié au CrateRenderer (BER) : le cube JSON ne s'affiche pas
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.INVISIBLE; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public net.minecraft.block.entity.BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new CrateBlockEntity(pos, state);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos,
                                 PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(player instanceof ServerPlayerEntity spl)) return ActionResult.PASS;

        // une seule ouverture à la fois par crate
        if (world.getBlockEntity(pos) instanceof CrateBlockEntity be && be.isBusy(world.getTime())) {
            return ActionResult.CONSUME;
        }
        var stack = player.getMainHandStack();
        if (!stack.isOf(HarborBlocks.CRATE_KEY)) {
            spl.sendMessage(Text.literal("Il te faut une Clé de crate pour l'ouvrir.")
                    .formatted(Formatting.GRAY), true);
            world.playSound(null, pos, SoundEvents.BLOCK_CHEST_LOCKED, SoundCategory.BLOCKS, 0.7f, 1.1f);
            return ActionResult.CONSUME;
        }
        stack.decrement(1);   // la clé est consommée
        if (world.getBlockEntity(pos) instanceof CrateBlockEntity be) {
            be.setBusy(world.getTime() + gg.echelon.harbor.game.Crates.TOTAL_TICKS + 10);
        }
        gg.echelon.harbor.game.Crates.open(spl, pos);
        return ActionResult.CONSUME;
    }
}
