package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborAutomation;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.Block;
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
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * SCIE AUTOMATIQUE — bâti + carter moteur (modèle JSON multi-éléments) ; la
 * LAME CIRCULAIRE qui tourne est dessinée par le BER ({@code SawmillRenderer}).
 * Orientée à la pose : elle travaille la face vers laquelle elle regarde.
 *
 * Clic droit avec un plant = remplir la réserve de replantation · clic droit
 * carburant = alimenter · sneak main vide = état · clic droit main vide =
 * inventaire (1 réserve de plants + 8 sorties).
 */
public class SawmillBlock extends BlockWithEntity {

    public static final MapCodec<SawmillBlock> CODEC = createCodec(SawmillBlock::new);

    /** table basse + carter moteur : silhouette de scie d'atelier. */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(0, 0, 0, 16, 9, 16),
            createCuboidShape(2, 9, 9, 14, 15, 15));

    public SawmillBlock(Settings settings) {
        super(settings);
        setDefaultState(getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
    }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(Properties.HORIZONTAL_FACING);
    }

    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        // la scie REGARDE l'arbre : on la pose face à ce que vise le joueur
        return getDefaultState().with(Properties.HORIZONTAL_FACING, ctx.getHorizontalPlayerFacing());
    }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new SawmillBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborAutomation.SAWMILL_BE) return null;
        return (w, p, s, be) -> ((SawmillBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof SawmillBlockEntity be)) return ActionResult.PASS;

        ItemStack main = player.getMainHandStack();

        // réserve de replantation : les plants vont dans le slot 0
        if (!player.isSneaking() && main.isIn(ItemTags.SAPLINGS)) {
            ItemStack cur = be.getStack(0);
            if (cur.isEmpty()) {
                be.setStack(0, main.copy());
                main.setCount(0);
            } else if (ItemStack.areItemsAndComponentsEqual(cur, main)) {
                int move = Math.min(cur.getMaxCount() - cur.getCount(), main.getCount());
                if (move <= 0) {
                    player.sendMessage(Text.literal("§7🪚 Réserve de plants pleine."), true);
                    return ActionResult.CONSUME;
                }
                cur.increment(move);
                main.decrement(move);
                be.markDirty();
            } else {
                player.sendMessage(Text.literal("§7🪚 Un seul type de plant à la fois."), true);
                return ActionResult.CONSUME;
            }
            world.playSound(null, pos, SoundEvents.BLOCK_GRASS_PLACE,
                    SoundCategory.BLOCKS, 0.7f, 1.1f);
            return ActionResult.CONSUME;
        }

        int perItem = HarborAutomation.fuelValue(main);
        if (perItem > 0 && !player.isSneaking()) {
            int room = HarborAutomation.FUEL_CAP - be.fuel();
            if (room <= 0) {
                player.sendMessage(Text.literal("§7🪚 Scie pleine ("
                        + HarborAutomation.FUEL_CAP + " charges)."), true);
                return ActionResult.CONSUME;
            }
            int use = Math.min(main.getCount(), (room + perItem - 1) / perItem);
            int accepted = be.addFuel(use * perItem);
            if (!player.isCreative()) main.decrement(use);
            world.playSound(null, pos, SoundEvents.BLOCK_METAL_PLACE,
                    SoundCategory.BLOCKS, 0.7f, 0.9f);
            player.sendMessage(Text.literal("§b🪚 §fScie alimentée §7— §f+" + accepted
                    + " §7charge(s) §8(" + be.fuel() + "/" + HarborAutomation.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        if (player.isSneaking() && main.isEmpty()) {
            player.sendMessage(Text.literal("§b🪚 Scie §7— charges : §f" + be.fuel()
                    + "§7/" + HarborAutomation.FUEL_CAP + " · " + be.status()), true);
            return ActionResult.SUCCESS;
        }

        if (player instanceof ServerPlayerEntity spl) {
            spl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, be, 1),
                    Text.translatable("block.harbor.sawmill")));
        }
        return ActionResult.SUCCESS;
    }

    /** à la pose, la scie DIT ce qu'elle fait — un bloc muet se lit comme cassé. */
    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient || !(placer instanceof PlayerEntity player)) return;
        gg.echelon.harbor.game.Notify.info(player, Text.literal("§b🪚 §fScie posée §7— elle abat l'arbre §fdevant sa face§7 "
                + "(" + SawmillBlockEntity.REACH + " blocs). Elle tourne §een veilleuse§7 ; "
                + "planches / bûches / charbon = §bplein régime§7. "
                + "§8(un plant dans le slot 0 = replantation · sneak main vide = état)"));
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos,
                                   BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
