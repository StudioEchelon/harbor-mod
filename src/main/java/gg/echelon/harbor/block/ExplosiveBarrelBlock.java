package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;
import net.minecraft.world.explosion.Explosion;

/**
 * Baril de poudre : un coup allume la mèche (2 s), une flèche/un trident
 * l'allume à distance (0,6 s). L'explosion blesse les entités mais épargne le
 * décor, et allume les barils voisins en chaîne.
 */
public class ExplosiveBarrelBlock extends BlockWithEntity {

    public static final MapCodec<ExplosiveBarrelBlock> CODEC = createCodec(ExplosiveBarrelBlock::new);
    private static final VoxelShape SHAPE = createCuboidShape(2, 0, 2, 14, 15, 14);

    public ExplosiveBarrelBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }

    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.INVISIBLE; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new ExplosiveBarrelBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == HarborBlocks.EXPLOSIVE_BARREL_BE
                ? (w, p, s, be) -> ExplosiveBarrelBlockEntity.tick(w, p, s, (ExplosiveBarrelBlockEntity) be)
                : null;
    }

    /** Coup au corps à corps → mèche de 2 s (le temps de reculer). */
    @Override
    protected void onBlockBreakStart(BlockState state, World world, BlockPos pos, PlayerEntity player) {
        if (world.getBlockEntity(pos) instanceof ExplosiveBarrelBlockEntity be) be.prime(40);
    }

    /** Flèche, trident, boule de neige… → mèche courte : détonation à distance. */
    @Override
    protected void onProjectileHit(World world, BlockState state, BlockHitResult hit, ProjectileEntity projectile) {
        if (world.getBlockEntity(hit.getBlockPos()) instanceof ExplosiveBarrelBlockEntity be) be.prime(12);
    }

    /** Pris dans une explosion → réaction en chaîne. */
    @Override
    public void onDestroyedByExplosion(World world, BlockPos pos, Explosion explosion) {
        detonate(world, pos);
    }

    public static void detonate(World world, BlockPos pos) {
        if (world.isClient) return;
        world.removeBlock(pos, false);
        world.createExplosion(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                3.2f, World.ExplosionSourceType.NONE);
        if (world instanceof ServerWorld sw) {
            sw.spawnParticles(ParticleTypes.EXPLOSION_EMITTER,
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 1, 0, 0, 0, 0);
            sw.spawnParticles(ParticleTypes.LAVA,
                    pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 14, 0.3, 0.3, 0.3, 0.1);
            sw.playSound(null, pos, SoundEvents.ENTITY_GENERIC_EXPLODE.value(),
                    SoundCategory.BLOCKS, 1f, 0.9f);
        }
        // allume les barils voisins (mèche courte aléatoire → cascade dramatique)
        for (BlockPos n : BlockPos.iterate(pos.add(-3, -2, -3), pos.add(3, 2, 3))) {
            if (world.getBlockState(n).getBlock() instanceof ExplosiveBarrelBlock
                    && world.getBlockEntity(n) instanceof ExplosiveBarrelBlockEntity nb) {
                nb.prime(4 + world.getRandom().nextInt(10));
            }
        }
    }
}
