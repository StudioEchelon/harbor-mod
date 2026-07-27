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
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * ÉPOUVANTAIL — poteau + tunique + tête de citrouille (modèle 3D en JSON, pas
 * de renderer). Il tient les {@link gg.echelon.harbor.entity.CrowEntity} à
 * distance dans un rayon de {@value ScarecrowBlockEntity#RADIUS} blocs, mais
 * il s'use : chaque corbeau repoussé lui coûte 1 point sur
 * {@value ScarecrowBlockEntity#MAX_DURABILITY}, et à 0 il se casse.
 *
 * <p><b>Réparation</b> : clic droit avec du foin (+{@value #REPAIR_HAY}), du
 * blé (+{@value #REPAIR_WHEAT}) ou de la laine / du tissu
 * (+{@value #REPAIR_WOOL}). Clic droit main vide : état d'usure.</p>
 */
public class ScarecrowBlock extends BlockWithEntity {

    public static final MapCodec<ScarecrowBlock> CODEC = createCodec(ScarecrowBlock::new);

    public static final DirectionProperty FACING = Properties.HORIZONTAL_FACING;

    public static final int REPAIR_HAY = 6;
    public static final int REPAIR_WHEAT = 1;
    public static final int REPAIR_WOOL = 3;

    private static final VoxelShape SHAPE = createCuboidShape(3, 0, 3, 13, 16, 13);

    public ScarecrowBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(FACING, net.minecraft.util.math.Direction.NORTH));
    }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected void appendProperties(StateManager.Builder<net.minecraft.block.Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        return getDefaultState().with(FACING, ctx.getHorizontalPlayerFacing().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, BlockRotation rotation) {
        return state.with(FACING, rotation.rotate(state.get(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, BlockMirror mirror) {
        return state.rotate(mirror.getRotation(state.get(FACING)));
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new ScarecrowBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (world.isClient || type != HarborAgriculture.SCARECROW_BE) return null;
        return (w, p, s, be) -> ((ScarecrowBlockEntity) be).tickServer();
    }

    /** points rendus par un item de réparation (0 si l'item n'en est pas un). */
    public static int repairValue(ItemStack stack) {
        if (stack.isOf(Items.HAY_BLOCK)) return REPAIR_HAY;
        if (stack.isOf(Items.WHEAT)) return REPAIR_WHEAT;
        if (stack.isIn(ItemTags.WOOL) || stack.isOf(Items.STRING)) return REPAIR_WOOL;
        return 0;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof ScarecrowBlockEntity be)) return ActionResult.PASS;

        ItemStack main = player.getMainHandStack();
        int value = repairValue(main);
        if (value > 0) {
            int healed = be.repair(value);
            if (healed <= 0) {
                player.sendMessage(Text.literal("§7🎃 Épouvantail intact ("
                        + ScarecrowBlockEntity.MAX_DURABILITY + "/"
                        + ScarecrowBlockEntity.MAX_DURABILITY + ")."), true);
                return ActionResult.CONSUME;
            }
            if (!player.isCreative()) main.decrement(1);
            world.playSound(null, pos, SoundEvents.BLOCK_GRASS_PLACE, SoundCategory.BLOCKS, 0.8f, 0.9f);
            if (world instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.HAPPY_VILLAGER,
                        pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 6, 0.3, 0.4, 0.3, 0.0);
            }
            player.sendMessage(Text.literal("§6🎃 §fÉpouvantail rapiécé §7— §a+" + healed
                    + " §8(" + be.durability() + "/" + ScarecrowBlockEntity.MAX_DURABILITY + ")"), true);
            return ActionResult.CONSUME;
        }

        player.sendMessage(Text.literal("§6🎃 Épouvantail §7— état : §f" + be.durability()
                + "§7/" + ScarecrowBlockEntity.MAX_DURABILITY + " · rayon §f"
                + ScarecrowBlockEntity.RADIUS + " §7blocs · §f" + be.scaredTotal()
                + " §7corbeau(x) repoussé(s)"), true);
        return ActionResult.SUCCESS;
    }
}
