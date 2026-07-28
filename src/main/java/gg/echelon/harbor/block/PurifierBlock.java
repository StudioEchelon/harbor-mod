package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.game.Thirst;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.item.ItemStack;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** PURIFICATEUR D'EAU : clic droit → interface (récipient + barre de
 *  distillation). Raccourci conservé : accroupi + main nue = boire. */
public class PurifierBlock extends BlockWithEntity {

    public static final MapCodec<PurifierBlock> CODEC = createCodec(PurifierBlock::new);

    public PurifierBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new PurifierBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborBlocks.PURIFIER_BE) return null;
        return (w, p, s, be) -> ((PurifierBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof PurifierBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // raccourci : accroupi + main nue = boire une gorgée d'eau douce
        if (player.isSneaking() && hand.isEmpty() && player instanceof ServerPlayerEntity spl) {
            if (be.charges > 0) {
                be.charges--;
                be.markDirty();
                Thirst.drink(spl, 7f, "§b💧 §fPurificateur");
                world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_DRINK, SoundCategory.BLOCKS, 0.9f, 1.0f);
            } else {
                status(spl, be);   // jamais silencieux : on dit pourquoi ça ne coule pas
            }
            return ActionResult.SUCCESS;
        }

        // eau SALÉE en main (fiole ou gourde) → elle part au dessalement
        if (PurifierBlockEntity.isSalty(hand) && HarborMachines.feedSlot(be, 0, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_EMPTY, SoundCategory.BLOCKS, 0.9f, 0.8f);
            if (player instanceof ServerPlayerEntity spl) {
                spl.sendMessage(Text.literal("§2🌊 §fEau salée en cuve §7— dessalement dans §f"
                        + (PurifierBlockEntity.CYCLE / 20) + " s"
                        + (be.lit() ? "§7." : " §8(il faut du carburant !)")), true);
            }
            return ActionResult.SUCCESS;
        }

        // façon Raft : des planches en main → on nourrit le feu directement
        if (MachineKind.isFuel(hand) && HarborMachines.feedSlot(be, 1, hand)) {
            world.playSound(null, pos, SoundEvents.ITEM_AXE_STRIP, SoundCategory.BLOCKS, 0.8f, 0.9f);
            if (player instanceof ServerPlayerEntity spl) {
                spl.sendMessage(Text.literal("§6🔥 §fFeu alimenté §7— la distillation repart."), true);
            }
            return ActionResult.SUCCESS;
        }

        // gourde en main + charge prête → elle se remplit dans la main
        if (hand.getItem() instanceof CanteenItem canteen && !canteen.isFull(hand)
                && hand.getCount() == 1 && be.charges > 0) {
            be.charges--;
            canteen.fill(hand);
            be.markDirty();
            world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.1f);
            if (player instanceof ServerPlayerEntity spl) {
                spl.sendMessage(Text.literal("§b💧 §fGourde remplie d'eau douce §8(réserve "
                        + be.charges + "/" + PurifierBlockEntity.MAX_CHARGES + ")"), true);
            }
            return ActionResult.SUCCESS;
        }

        // main vide → on récupère ce qui attend en sortie
        if (hand.isEmpty() && !player.isSneaking() && HarborMachines.takeOutput(be, player)) {
            world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.8f, 1.1f);
            return ActionResult.SUCCESS;
        }

        if (player instanceof ServerPlayerEntity spl) status(spl, be);
        return HarborMachines.open(world, pos, player);
    }

    /** les trois états du purificateur, en une ligne d'actionbar. */
    private static void status(ServerPlayerEntity pl, PurifierBlockEntity be) {
        String state;
        if (!be.lit()) {
            state = "§c éteint §7(donne-lui des planches ou du charbon)";
        } else if (be.desalting()) {
            state = "§2 dessalement §7en cours §f" + be.pct() + " %";
        } else {
            state = "§b distillation §f" + be.pct() + " %";
        }
        pl.sendMessage(Text.literal("§3⚗ Purificateur §7—" + state
                + " §8· réserve " + be.charges + "/" + PurifierBlockEntity.MAX_CHARGES), true);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
