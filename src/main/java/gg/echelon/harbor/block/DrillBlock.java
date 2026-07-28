package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborAutomation;
import gg.echelon.harbor.HarborMachines;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;

/**
 * FOREUSE MINIÈRE — bâti sur pieds + carter moteur (modèle JSON multi-éléments),
 * la TÊTE DE FORAGE qui tourne sous la machine est dessinée par le BER
 * ({@code DrillRenderer}).
 *
 * Clic droit carburant = alimenter · sneak main vide = état (profondeur, ETA)
 * · clic droit sinon = inventaire 9 slots, extraction hopper par le bas.
 */
public class DrillBlock extends BlockWithEntity {

    public static final MapCodec<DrillBlock> CODEC = createCodec(DrillBlock::new);

    /** socle plein + carter plus étroit (silhouette de bâti). */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(0, 0, 0, 16, 4, 16),
            createCuboidShape(2, 4, 2, 14, 14, 14),
            createCuboidShape(5, 14, 5, 11, 16, 11));

    public DrillBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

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
        return new DrillBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborAutomation.DRILL_BE) return null;
        return (w, p, s, be) -> ((DrillBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof DrillBlockEntity be)) return ActionResult.PASS;

        ItemStack main = player.getMainHandStack();
        int perItem = HarborAutomation.fuelValue(main);
        if (perItem > 0 && !player.isSneaking()) {
            int room = HarborAutomation.FUEL_CAP - be.fuel();
            if (room <= 0) {
                player.sendMessage(Text.literal("§7⛏ Foreuse pleine ("
                        + HarborAutomation.FUEL_CAP + " charges)."), true);
                return ActionResult.CONSUME;
            }
            int use = Math.min(main.getCount(), (room + perItem - 1) / perItem);
            int accepted = be.addFuel(use * perItem);
            if (!player.isCreative()) main.decrement(use);
            world.playSound(null, pos, SoundEvents.BLOCK_METAL_PLACE,
                    SoundCategory.BLOCKS, 0.7f, 0.9f);
            player.sendMessage(Text.literal("§b⛏ §fForeuse alimentée §7— §f+" + accepted
                    + " §7charge(s) §8(" + be.fuel() + "/" + HarborAutomation.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        if (player.isSneaking() && main.isEmpty()) {
            player.sendMessage(Text.literal("§b⛏ Foreuse §7— charges : §f" + be.fuel()
                    + "§7/" + HarborAutomation.FUEL_CAP + " · " + be.status()), true);
            return ActionResult.SUCCESS;
        }

        if (player instanceof ServerPlayerEntity spl) {
            spl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, be, 1),
                    Text.translatable("block.harbor.drill")));
        }
        return ActionResult.SUCCESS;
    }

    /** à la pose, la foreuse DIT ce qu'elle fait — un bloc muet se lit comme cassé. */
    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient || !(placer instanceof PlayerEntity player)) return;
        gg.echelon.harbor.game.Notify.info(player, Text.literal("§b⛏ §fForeuse posée §7— elle perce un puits §fsous elle§7. "
                + "Elle tourne §een veilleuse§7 ; planches / bûches / charbon = §bplein régime§7. "
                + "§8(sneak main vide = état)"));
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos,
                                   BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
