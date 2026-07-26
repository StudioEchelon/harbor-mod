package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.world.WorldAccess;
import net.minecraft.world.WorldView;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * REDSTONE VERTE — fil posable sur les 6 faces (sol, murs, plafond).
 *
 * FACING = direction vers le bloc support (DOWN = posée au sol).
 * Propagation custom : BFS multi-source, puissance 15 décroissante entre
 * fils verts adjacents (6-voisinage, donc les angles intérieurs passent).
 * Interop vanilla : lit la puissance émise par les sources (levier, bouton,
 * torche, fil rouge…) et fournit du weak power aux mécanismes adjacents
 * + du strong power au bloc support.
 */
public class GreenRedstoneBlock extends Block {

    public static final DirectionProperty FACING = Properties.FACING;
    public static final IntProperty POWER = Properties.POWER;

    /** Taille max d'un réseau recalculé d'un coup (garde-fou perfs). */
    private static final int MAX_NETWORK = 1024;

    /** Faux pendant le calcul des entrées externes (anti-feedback, comme wiresGivePower vanilla). */
    private static boolean givesPower = true;
    /** Vrai pendant un recalcul (les neighborUpdate en cascade sont ignorés). */
    private static boolean updating = false;

    private static final DustParticleEffect GREEN_DUST =
            new DustParticleEffect(new Vector3f(0x5A / 255f, 0xE6 / 255f, 0x8C / 255f), 0.8f);

    private static final Map<Direction, VoxelShape> SHAPES = new HashMap<>();
    static {
        SHAPES.put(Direction.DOWN,  Block.createCuboidShape(0, 0, 0, 16, 1, 16));
        SHAPES.put(Direction.UP,    Block.createCuboidShape(0, 15, 0, 16, 16, 16));
        SHAPES.put(Direction.NORTH, Block.createCuboidShape(0, 0, 0, 16, 16, 1));
        SHAPES.put(Direction.SOUTH, Block.createCuboidShape(0, 0, 15, 16, 16, 16));
        SHAPES.put(Direction.WEST,  Block.createCuboidShape(0, 0, 0, 1, 16, 16));
        SHAPES.put(Direction.EAST,  Block.createCuboidShape(15, 0, 0, 16, 16, 16));
    }

    public GreenRedstoneBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(FACING, Direction.DOWN).with(POWER, 0));
    }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(FACING, POWER);
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        return SHAPES.get(state.get(FACING));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        return VoxelShapes.empty();
    }

    // ── placement / support ──────────────────────────────────────────

    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        // face cliquée d'abord, sinon première face qui a un support
        Direction clicked = ctx.getSide().getOpposite();
        BlockState s = getDefaultState().with(FACING, clicked);
        if (s.canPlaceAt(ctx.getWorld(), ctx.getBlockPos())) return s;
        for (Direction d : ctx.getPlacementDirections()) {
            s = getDefaultState().with(FACING, d);
            if (s.canPlaceAt(ctx.getWorld(), ctx.getBlockPos())) return s;
        }
        return null;
    }

    @Override
    protected boolean canPlaceAt(BlockState state, WorldView world, BlockPos pos) {
        Direction d = state.get(FACING);
        BlockPos support = pos.offset(d);
        return world.getBlockState(support).isSideSolidFullSquare(world, support, d.getOpposite());
    }

    @Override
    protected BlockState getStateForNeighborUpdate(BlockState state, Direction direction, BlockState neighborState,
                                                   WorldAccess world, BlockPos pos, BlockPos neighborPos) {
        if (direction == state.get(FACING) && !state.canPlaceAt(world, pos)) {
            return net.minecraft.block.Blocks.AIR.getDefaultState();
        }
        return state;
    }

    // ── émission de puissance ────────────────────────────────────────

    @Override
    protected boolean emitsRedstonePower(BlockState state) {
        return givesPower;
    }

    @Override
    protected int getWeakRedstonePower(BlockState state, BlockView world, BlockPos pos, Direction direction) {
        return givesPower ? state.get(POWER) : 0;
    }

    @Override
    protected int getStrongRedstonePower(BlockState state, BlockView world, BlockPos pos, Direction direction) {
        // strong power uniquement à travers le bloc support (comme le fil vanilla avec le sol)
        return givesPower && direction == state.get(FACING).getOpposite() ? state.get(POWER) : 0;
    }

    // ── hooks de recalcul ────────────────────────────────────────────

    @Override
    protected void onBlockAdded(BlockState state, World world, BlockPos pos, BlockState oldState, boolean notify) {
        if (!oldState.isOf(this)) recalc(world, pos);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        super.onStateReplaced(state, world, pos, newState, moved);
        if (!newState.isOf(this) && !world.isClient) {
            // fil retiré : réveille les réseaux voisins
            for (Direction d : Direction.values()) {
                BlockPos n = pos.offset(d);
                if (world.getBlockState(n).isOf(this)) recalc(world, n);
            }
            world.updateNeighborsAlways(pos, this);
        }
    }

    @Override
    protected void neighborUpdate(BlockState state, World world, BlockPos pos, Block sourceBlock,
                                  BlockPos sourcePos, boolean notify) {
        if (world.isClient) return;
        if (!state.canPlaceAt(world, pos)) {
            dropStacks(state, world, pos);
            world.removeBlock(pos, false);
            return;
        }
        recalc(world, pos);
    }

    // ── propagation BFS ──────────────────────────────────────────────

    private void recalc(World world, BlockPos origin) {
        if (world.isClient || updating) return;
        updating = true;
        try {
            // 1) composante connexe de fils verts (6-voisinage)
            Set<BlockPos> network = new HashSet<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            network.add(origin.toImmutable());
            queue.add(origin.toImmutable());
            while (!queue.isEmpty() && network.size() < MAX_NETWORK) {
                BlockPos p = queue.poll();
                for (Direction d : Direction.values()) {
                    BlockPos n = p.offset(d);
                    if (!network.contains(n) && world.getBlockState(n).isOf(this)) {
                        network.add(n);
                        queue.add(n);
                    }
                }
            }

            // 2) puissance externe reçue par chaque fil (sources vanilla, fils rouges…)
            Map<BlockPos, Integer> power = new HashMap<>();
            givesPower = false; // nos propres fils ne comptent pas comme source
            try {
                for (BlockPos p : network) power.put(p, externalPower(world, p));
            } finally {
                givesPower = true;
            }

            // 3) diffusion décroissante multi-source (Dijkstra simplifié : 16 passes max)
            boolean changed = true;
            while (changed) {
                changed = false;
                for (BlockPos p : network) {
                    int best = power.get(p);
                    for (Direction d : Direction.values()) {
                        Integer np = power.get(p.offset(d));
                        if (np != null && np - 1 > best) best = np - 1;
                    }
                    if (best != power.get(p)) {
                        power.put(p, best);
                        changed = true;
                    }
                }
            }

            // 4) applique et notifie
            for (BlockPos p : network) {
                BlockState s = world.getBlockState(p);
                if (!s.isOf(this)) continue;
                int val = Math.max(0, Math.min(15, power.get(p)));
                if (s.get(POWER) != val) {
                    world.setBlockState(p, s.with(POWER, val), Block.NOTIFY_ALL);
                    world.updateNeighborsAlways(p, this);
                    // strong power : les voisins du bloc support doivent aussi être notifiés
                    world.updateNeighborsAlways(p.offset(s.get(FACING)), this);
                }
            }
        } finally {
            updating = false;
        }
    }

    /** Puissance émise vers ce fil par ses voisins non-verts (interop vanilla). */
    private int externalPower(World world, BlockPos pos) {
        int max = 0;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.offset(d);
            if (world.getBlockState(n).isOf(this)) continue;
            max = Math.max(max, world.getEmittedRedstonePower(n, d));
            if (max >= 15) return 15;
        }
        return max;
    }

    // ── particules vertes quand alimentée ────────────────────────────

    @Override
    public void randomDisplayTick(BlockState state, World world, BlockPos pos, Random random) {
        if (state.get(POWER) <= 0 || random.nextInt(3) != 0) return;
        Direction f = state.get(FACING);
        double x = pos.getX() + 0.5 + f.getOffsetX() * 0.44 + (random.nextDouble() - 0.5) * (f.getOffsetX() == 0 ? 0.7 : 0.0);
        double y = pos.getY() + 0.5 + f.getOffsetY() * 0.44 + (random.nextDouble() - 0.5) * (f.getOffsetY() == 0 ? 0.7 : 0.0);
        double z = pos.getZ() + 0.5 + f.getOffsetZ() * 0.44 + (random.nextDouble() - 0.5) * (f.getOffsetZ() == 0 ? 0.7 : 0.0);
        world.addParticle(GREEN_DUST, x, y, z, 0, 0, 0);
    }
}
