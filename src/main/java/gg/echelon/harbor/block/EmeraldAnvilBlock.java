package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * ENCLUME EN ÉMERAUDE : la station des Enchantements Émeraude. Clic droit =
 * écran ({@link gg.echelon.harbor.game.EmeraldAnvil}). Bloc « meuble » sans
 * block entity — tout l'état vit dans l'inventaire du joueur, toute la logique
 * est serveur. Silhouette d'enclume (socle / taille / table), sans facing pour
 * rester sur une seule variante de modèle.
 */
public class EmeraldAnvilBlock extends Block {

    /** socle + taille + table : la silhouette classique, toutes orientations. */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            Block.createCuboidShape(2, 0, 2, 14, 4, 14),
            Block.createCuboidShape(4, 4, 4, 12, 10, 12),
            Block.createCuboidShape(1, 10, 3, 15, 16, 13));

    public EmeraldAnvilBlock(Settings settings) {
        super(settings);
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity spl) {
            world.playSound(null, pos, SoundEvents.BLOCK_ANVIL_USE, SoundCategory.BLOCKS, 0.5f, 1.3f);
            gg.echelon.harbor.game.EmeraldAnvil.open(spl);
        }
        return ActionResult.SUCCESS;
    }
}
