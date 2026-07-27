package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborCrane;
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
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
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
 * LA GRUE DE RÉCUPÉRATION — un SEUL bloc maître (le treuil) ; tout le mât,
 * le bras, le câble et le crochet sont dessinés par le BER côté client
 * (CraneRenderer) — pas de vrai multiblock, mais une hitbox haute (mât).
 * Clic droit fuel (planches/charbon) = nourrir, sneak main vide = état,
 * clic droit sinon = inventaire (coffre 9 slots vanilla, extraction hopper
 * par le bas). Le vrai travail est dans {@link CraneBlockEntity}.
 */
public class CraneBlock extends BlockWithEntity {

    public static final MapCodec<CraneBlock> CODEC = createCodec(CraneBlock::new);

    /**
     * Base pleine + amorce de mât sur UN bloc seulement.
     *
     * <p>La forme précédente montait à 78/16 (~5 blocs). C'était inopérant et
     * nuisible : le moteur de collision ne teste que les positions de blocs
     * réellement traversées, donc rien ne collisionnait au-delà de ~1 bloc, et
     * le raycast d'outline ne peut pas toucher un volume qui ne passe pas par
     * la position du bloc. Résultat : boîte de sélection géante et collisions
     * fantômes incohérentes. On garde donc l'amorce utile, le reste du mât est
     * purement visuel (BER).</p>
     */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            VoxelShapes.fullCube(),
            createCuboidShape(5, 16, 5, 11, 32, 11));

    public CraneBlock(Settings settings) { super(settings); }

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
        return new CraneBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborCrane.CRANE_BE) return null;
        return (w, p, s, be) -> ((CraneBlockEntity) be).tickServer();
    }

    /** charges de fuel par item : planches = 1, charbon = 4, sinon 0. */
    private static int fuelValue(ItemStack stack) {
        if (stack.isIn(ItemTags.PLANKS)) return 1;
        if (stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL)) return 4;
        return 0;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof CraneBlockEntity be)) return ActionResult.PASS;

        var main = player.getMainHandStack();
        int perItem = fuelValue(main);
        if (perItem > 0 && !player.isSneaking()) {
            // on convertit autant d'items que la réserve accepte (arrondi supérieur)
            int room = CraneBlockEntity.FUEL_CAP - be.fuel();
            if (room <= 0) {
                player.sendMessage(Text.literal("§7⚓ Grue pleine ("
                        + CraneBlockEntity.FUEL_CAP + " charges)."), true);
                return ActionResult.CONSUME;
            }
            int use = Math.min(main.getCount(), (room + perItem - 1) / perItem);
            int accepted = be.addFuel(use * perItem);
            if (!player.isCreative()) main.decrement(use);
            world.playSound(null, pos, SoundEvents.BLOCK_CHAIN_PLACE,
                    SoundCategory.BLOCKS, 0.7f, 1.1f);
            player.sendMessage(Text.literal("§b⚓ §fGrue alimentée §7— §f+" + accepted
                    + " §7charge(s) §8(" + be.fuel() + "/" + CraneBlockEntity.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        if (player.isSneaking() && main.isEmpty()) {
            String status = be.fuel() <= 0
                    ? "§cà alimenter §7(planches / charbon)"
                    : "§fprochaine tentative dans ~§b" + be.etaSeconds() + " s";
            player.sendMessage(Text.literal("§b⚓ Grue §7— charges : §f" + be.fuel()
                    + "§7/" + CraneBlockEntity.FUEL_CAP + " · " + status), true);
            return ActionResult.SUCCESS;
        }

        // inventaire : coffre vanilla 9 slots (extraction hopper par le bas)
        if (player instanceof ServerPlayerEntity spl) {
            spl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, be, 1),
                    Text.translatable("block.harbor.crane")));
        }
        return ActionResult.SUCCESS;
    }

    /** casse : le contenu tombe au sol, jamais détruit. */
    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos,
                                   BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
