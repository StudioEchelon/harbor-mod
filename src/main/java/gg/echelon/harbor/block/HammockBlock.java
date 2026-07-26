package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * HAMAC : clic droit = point de réapparition. La nuit, on s'y allonge —
 * quand tout l'équipage en ligne est couché, le matin arrive.
 */
public class HammockBlock extends Block {

    private static final VoxelShape SHAPE = Block.createCuboidShape(0, 0, 0, 16, 3, 16);

    /** joueurs couchés cette nuit (reset au matin / au skip) */
    private static final Set<UUID> RESTING = new HashSet<>();

    public HammockBlock(Settings settings) { super(settings); }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        ServerPlayerEntity pl = (ServerPlayerEntity) player;
        ServerWorld sw = (ServerWorld) world;

        // point de réapparition, sans lit
        pl.setSpawnPoint(sw.getRegistryKey(), pos, pl.getYaw(), true, false);
        world.playSound(null, pos, SoundEvents.BLOCK_WOOL_PLACE, SoundCategory.BLOCKS, 0.8f, 0.9f);

        if (!sw.isNight()) {
            pl.sendMessage(Text.literal("§a⚓ Point d'ancrage défini sur le hamac."), true);
            return ActionResult.SUCCESS;
        }

        // la nuit : on se couche, et si tout le monde dort on saute au matin
        RESTING.add(pl.getUuid());
        long awake = sw.getPlayers().stream()
                .filter(p -> !p.isSpectator() && !RESTING.contains(p.getUuid())).count();
        if (awake == 0) {
            sw.setTimeOfDay(sw.getTimeOfDay() - sw.getTimeOfDay() % 24000L + 24000L);
            RESTING.clear();
            for (ServerPlayerEntity p : sw.getPlayers()) {
                p.sendMessage(Text.literal("§e🌅 L'équipage se réveille — nouveau jour."), true);
            }
        } else {
            pl.sendMessage(Text.literal("§7Tu somnoles… encore " + awake + " éveillé(s)."), true);
        }
        return ActionResult.SUCCESS;
    }
}
