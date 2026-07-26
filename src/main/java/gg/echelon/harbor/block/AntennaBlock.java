package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;
import org.joml.Vector3f;

/** Antenne : relie l'ordinateur au réseau. Diode rouge qui clignote. */
public class AntennaBlock extends Block {

    private static final VoxelShape SHAPE = createCuboidShape(6, 0, 6, 10, 16, 10);

    public AntennaBlock(Settings settings) { super(settings); }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public void randomDisplayTick(BlockState state, World world, BlockPos pos, Random random) {
        if (random.nextFloat() < 0.5f) {
            world.addParticle(new DustParticleEffect(new Vector3f(1f, 0.25f, 0.2f), 0.7f),
                    pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 0, 0, 0);
        }
    }
}
