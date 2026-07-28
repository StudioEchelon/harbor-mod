package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.IntProperty;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

/**
 * CREUSET : pierre (cobble + chaleur dessous → 1 seau de lave) ou bois
 * (feuilles/pousses → 1 seau d'eau). LEVEL 0-4 = fluide qui monte.
 * Clic droit → interface (matière, seau vide, sortie, jauge de fluide).
 */
public class CrucibleBlock extends BlockWithEntity {

    public static final MapCodec<CrucibleBlock> CODEC = createCodec(s -> new CrucibleBlock(s, false));
    public static final IntProperty LEVEL = IntProperty.of("level", 0, 4);
    private static final VoxelShape SHAPE = createCuboidShape(1, 0, 1, 15, 12, 15);

    public final boolean wood;

    public CrucibleBlock(Settings settings, boolean wood) {
        super(settings);
        this.wood = wood;
        setDefaultState(getDefaultState().with(LEVEL, 0));
    }

    private CrucibleBlock(Settings settings) { this(settings, false); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected void appendProperties(StateManager.Builder<net.minecraft.block.Block, BlockState> builder) {
        builder.add(LEVEL);
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new CrucibleBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == HarborExNihilo.CRUCIBLE_BE && !world.isClient
                ? (w, p, s, be) -> CrucibleBlockEntity.tick(w, p, s, (CrucibleBlockEntity) be)
                : null;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (world.getBlockEntity(pos) instanceof CrucibleBlockEntity be) {
            net.minecraft.item.ItemStack hand = player.getMainHandStack();
            // état lisible : sans ça, un creuset de pierre posé sans feu dessous
            // avale la matière et ne dit JAMAIS pourquoi il ne fond rien.
            if (player.isSneaking() && hand.isEmpty()) {
                boolean hot = wood || CrucibleBlockEntity.heated(world, pos);
                player.sendMessage(Text.literal("§b🜂 Creuset §7— à fondre : §f" + be.solid
                        + "§7 · fondu : §f" + be.molten + "§7/4 · "
                        + (hot ? "§achaleur OK"
                               : "§c⚠ AUCUNE CHALEUR §7— pose du §ffeu / lave / magma / feu de camp §7DESSOUS")), true);
                return ActionResult.SUCCESS;
            }
            // façon Raft : matière en main → slot 0, seau vide → slot 1
            for (int slot = 0; slot <= 1; slot++) {
                if (!hand.isEmpty() && be.kind().acceptsAt(slot, hand)
                        && HarborMachines.feedSlot(be, slot, hand)) {
                    world.playSound(null, pos, slot == 1
                                    ? net.minecraft.sound.SoundEvents.ITEM_BUCKET_EMPTY
                                    : net.minecraft.sound.SoundEvents.BLOCK_STONE_PLACE,
                            net.minecraft.sound.SoundCategory.BLOCKS, 0.8f, 1.0f);
                    return ActionResult.SUCCESS;
                }
            }
            // main vide → on récupère le seau plein
            if (hand.isEmpty() && !player.isSneaking() && HarborMachines.takeOutput(be, player)) {
                world.playSound(null, pos, net.minecraft.sound.SoundEvents.ENTITY_ITEM_PICKUP,
                        net.minecraft.sound.SoundCategory.BLOCKS, 0.8f, 1.0f);
                return ActionResult.SUCCESS;
            }
        }
        return HarborMachines.open(world, pos, player);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
