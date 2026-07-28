package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborMachines;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.game.Thirst;
import gg.echelon.harbor.item.CanteenItem;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** RÉCUPÉRATEUR DE PLUIE : clic droit → interface (récipient à remplir + jauge
 *  de bac). Raccourci conservé : accroupi + main nue = boire une gorgée. */
public class RainCollectorBlock extends BlockWithEntity {

    public static final MapCodec<RainCollectorBlock> CODEC = createCodec(RainCollectorBlock::new);

    public RainCollectorBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new RainCollectorBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborRaftItems.RAIN_COLLECTOR_BE) return null;
        return (w, p, s, be) -> ((RainCollectorBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient || !(world.getBlockEntity(pos) instanceof RainCollectorBlockEntity be)) {
            return HarborMachines.open(world, pos, player);
        }
        ItemStack hand = player.getMainHandStack();

        // raccourci : accroupi + main nue = boire directement au bac
        if (player.isSneaking() && hand.isEmpty() && player instanceof ServerPlayerEntity spl) {
            if (be.water > 0) {
                be.water--;
                be.markDirty();
                Thirst.drink(spl, 7f, "§b💧 §fEau de pluie");
                world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_DRINK, SoundCategory.BLOCKS, 0.9f, 1.0f);
            } else {
                status(spl, be, world);
            }
            return ActionResult.SUCCESS;
        }

        // l'eau de pluie est DOUCE : une bouteille en verre en ressort potable
        // (c'est la voie « gratuite mais lente » face au purificateur)
        if (hand.isOf(Items.GLASS_BOTTLE) && be.water > 0 && player instanceof ServerPlayerEntity spl) {
            be.water--;
            be.markDirty();
            if (!spl.isCreative()) hand.decrement(1);
            ItemStack pure = new ItemStack(HarborNewItems.FRESH_WATER_BOTTLE);
            if (!spl.getInventory().insertStack(pure)) spl.dropItem(pure, false);
            world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.1f);
            spl.sendMessage(Text.literal("§b💧 §fFiole d'eau douce §7puisée au bac §8(reste "
                    + be.water + "/4)"), true);
            return ActionResult.SUCCESS;
        }

        // gourde SALÉE : le bac ne dessale pas, il le dit clairement
        if (hand.getItem() instanceof CanteenItem && CanteenItem.isSalt(hand)
                && player instanceof ServerPlayerEntity spl) {
            spl.sendMessage(Text.literal("§2🧂 §7Cette gourde est pleine d'eau salée §8— "
                    + "le bac ne dessale pas, passe par le purificateur."), true);
            return ActionResult.SUCCESS;
        }

        if (player instanceof ServerPlayerEntity spl) status(spl, be, world);
        return HarborMachines.open(world, pos, player);
    }

    /** état du bac en une ligne : ce qu'il contient et s'il se remplit. */
    private static void status(ServerPlayerEntity pl, RainCollectorBlockEntity be, World world) {
        String rain = world.isRaining()
                ? (world.isSkyVisible(be.getPos().up()) ? "§9il pleut, ça se remplit"
                                                        : "§7il pleut mais le bac est couvert")
                : "§7pas de pluie — attends l'averse";
        pl.sendMessage(Text.literal("§9🌧 Récupérateur §7— bac §f" + be.water
                + "§7/4 §8· " + rain), true);
    }

    @Override
    protected void onStateReplaced(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
        HarborMachines.scatter(state, world, pos, newState);
        super.onStateReplaced(state, world, pos, newState, moved);
    }
}
