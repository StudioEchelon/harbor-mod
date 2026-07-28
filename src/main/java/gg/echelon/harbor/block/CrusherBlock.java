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
 * CONCASSEUR — cuve ouverte (modèle JSON multi-éléments) ; les DEUX ROULEAUX
 * qui tournent en sens inverse à l'intérieur sont dessinés par le BER
 * ({@code CrusherRenderer}).
 *
 * Clic droit avec un minerai brut = dépôt direct façon Raft · clic droit
 * carburant = alimenter · sneak main vide = état · clic droit main vide =
 * inventaire (3 entrées + 6 sorties).
 */
public class CrusherBlock extends BlockWithEntity {

    public static final MapCodec<CrusherBlock> CODEC = createCodec(CrusherBlock::new);

    /** cuve : socle plein + 4 parois, dessus ouvert (on voit les rouleaux). */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(0, 0, 0, 16, 4, 16),
            createCuboidShape(0, 4, 0, 16, 15, 2),
            createCuboidShape(0, 4, 14, 16, 15, 16),
            createCuboidShape(0, 4, 2, 2, 15, 14),
            createCuboidShape(14, 4, 2, 16, 15, 14));

    public CrusherBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return VoxelShapes.fullCube();
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext ctx) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new CrusherBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborAutomation.CRUSHER_BE) return null;
        return (w, p, s, be) -> ((CrusherBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof CrusherBlockEntity be)) return ActionResult.PASS;

        ItemStack main = player.getMainHandStack();

        // dépôt direct du minerai dans la première entrée libre
        if (!player.isSneaking() && CrusherBlockEntity.dustFor(main) != null) {
            for (int i = 0; i < CrusherBlockEntity.INPUTS; i++) {
                ItemStack cur = be.getStack(i);
                if (cur.isEmpty()) {
                    be.setStack(i, main.copy());
                    main.setCount(0);
                } else if (ItemStack.areItemsAndComponentsEqual(cur, main)) {
                    int move = Math.min(cur.getMaxCount() - cur.getCount(), main.getCount());
                    cur.increment(move);
                    main.decrement(move);
                    be.markDirty();
                } else {
                    continue;
                }
                world.playSound(null, pos, SoundEvents.BLOCK_STONE_PLACE,
                        SoundCategory.BLOCKS, 0.7f, 1.1f);
                return ActionResult.CONSUME;
            }
            player.sendMessage(Text.literal("§7⚙ Entrées du concasseur pleines."), true);
            return ActionResult.CONSUME;
        }

        int perItem = HarborAutomation.fuelValue(main);
        if (perItem > 0 && !player.isSneaking()) {
            int room = HarborAutomation.FUEL_CAP - be.fuel();
            if (room <= 0) {
                player.sendMessage(Text.literal("§7⚙ Concasseur plein ("
                        + HarborAutomation.FUEL_CAP + " charges)."), true);
                return ActionResult.CONSUME;
            }
            int use = Math.min(main.getCount(), (room + perItem - 1) / perItem);
            int accepted = be.addFuel(use * perItem);
            if (!player.isCreative()) main.decrement(use);
            world.playSound(null, pos, SoundEvents.BLOCK_METAL_PLACE,
                    SoundCategory.BLOCKS, 0.7f, 0.9f);
            player.sendMessage(Text.literal("§b⚙ §fConcasseur alimenté §7— §f+" + accepted
                    + " §7charge(s) §8(" + be.fuel() + "/" + HarborAutomation.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        if (player.isSneaking() && main.isEmpty()) {
            player.sendMessage(Text.literal("§b⚙ Concasseur §7— charges : §f" + be.fuel()
                    + "§7/" + HarborAutomation.FUEL_CAP + " · " + be.status()), true);
            return ActionResult.SUCCESS;
        }

        if (player instanceof ServerPlayerEntity spl) {
            spl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, be, 1),
                    Text.translatable("block.harbor.crusher")));
        }
        return ActionResult.SUCCESS;
    }

    /** à la pose, le concasseur DIT ce qu'il fait — un bloc muet se lit comme cassé. */
    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient || !(placer instanceof PlayerEntity player)) return;
        gg.echelon.harbor.game.Notify.info(player, Text.literal("§b⚙ §fConcasseur posé §7— §f1 minerai brut = 2 poudres§7 "
                + "(fer / or / cuivre). Il tourne §een veilleuse§7 ; "
                + "planches / bûches / charbon = §bplein régime§7. §8(sneak main vide = état)"));
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos,
                                   BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
