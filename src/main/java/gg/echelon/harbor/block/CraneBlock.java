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
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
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
 * <ul>
 *   <li>clic droit planches/charbon = nourrir (accélère le cycle) ;</li>
 *   <li><b>sneak + clic droit</b> (main vide ou pleine) = panneau d'état complet
 *       (zone, débris repérés, carburant, prochain cycle, inventaire plein) ;</li>
 *   <li>clic droit = inventaire (coffre 9 slots, extraction hopper par le bas)
 *       + une ligne d'état en barre d'action — un coffre vide sans explication,
 *       c'est exactement ce qui faisait passer la grue pour cassée.</li>
 * </ul>
 * Le vrai travail est dans {@link CraneBlockEntity}.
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

        // SNEAK + clic droit (main vide OU pleine) = panneau d'état complet.
        if (player.isSneaking()) {
            report(be, world, pos, player, false);
            return ActionResult.SUCCESS;
        }

        // inventaire : coffre vanilla 9 slots (extraction hopper par le bas)
        // + une ligne d'état en barre d'action, pour qu'un simple clic droit
        // main vide ne renvoie JAMAIS un coffre vide sans explication.
        report(be, world, pos, player, true);
        if (player instanceof ServerPlayerEntity spl) {
            spl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                    (syncId, inv, p) -> new GenericContainerScreenHandler(
                            ScreenHandlerType.GENERIC_9X1, syncId, inv, be, 1),
                    Text.translatable("block.harbor.crane")));
        }
        return ActionResult.SUCCESS;
    }

    /**
     * À la pose : on DIT ce que la grue fait. Une machine qui ne parle pas à la
     * pose se lit comme un bloc cassé — c'est exactement pour ça que la grue
     * passait pour « en panne » (elle attendait du carburant en silence).
     */
    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient || !(placer instanceof PlayerEntity player)) return;
        player.sendMessage(Text.literal("§b⚓ §fGrue posée §7— zone de §b"
                + CraneBlockEntity.RADIUS + " blocs §7(anneau au sol). Elle tourne §fen veilleuse§7 ; "
                + "planches / charbon = §bplus vite et plus de butin§7."), false);
    }

    /**
     * Panneau d'état. {@code compact} → une seule ligne en barre d'action
     * (accompagne l'ouverture de l'inventaire) ; sinon rapport complet en chat.
     * Le comptage des débris est un scan RÉEL de la zone au moment du clic.
     */
    private static void report(CraneBlockEntity be, World world, BlockPos pos,
                               PlayerEntity player, boolean compact) {
        int drifts = world instanceof ServerWorld sw ? be.driftsInZone(sw).size() : 0;
        boolean fed = be.fuel() > 0;

        if (compact) {
            player.sendMessage(Text.literal("§b⚓ §7Zone §f" + CraneBlockEntity.RADIUS
                    + "§7 blocs · §f" + drifts + "§7 débris · "
                    + (be.isFull() ? "§cinventaire plein"
                       : fed ? "§acharges " + be.fuel() : "§eveilleuse (0 charge)")), true);
            return;
        }

        player.sendMessage(Text.literal("§b⚓ §fGRUE DE RÉCUPÉRATION"), false);
        player.sendMessage(Text.literal("  §7Zone : §fcylindre de §b"
                + CraneBlockEntity.RADIUS + " blocs §7de rayon §8(anneau lumineux au sol)"), false);
        player.sendMessage(Text.literal("  §7Débris récupérables repérés : "
                + (drifts > 0 ? "§a" : "§c") + drifts
                + " §8(les mimics / luckyblocks / bouées ne comptent pas)"), false);
        player.sendMessage(Text.literal("  §7Carburant : §f" + be.fuel() + "§7/"
                + CraneBlockEntity.FUEL_CAP + " · "
                + (fed ? "§amode alimenté §8(cycle 10-15 s, 35 % de butin bonus)"
                       : "§eveilleuse §8(cycle 35-45 s, sans bonus — planches / charbon pour accélérer)")), false);
        player.sendMessage(Text.literal("  §7Prochaine tentative : §b~"
                + be.etaSeconds() + " s"), false);
        if (be.isFull()) {
            player.sendMessage(Text.literal("  §c⚠ Inventaire plein §7— videz les 9 slots "
                    + "(ou branchez un entonnoir SOUS la grue)."), false);
        }
    }

    /** casse : le contenu tombe au sol, jamais détruit. */
    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos,
                                   BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
