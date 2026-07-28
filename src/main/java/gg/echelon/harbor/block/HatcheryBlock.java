package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborNewItems;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * L'ÉCLOSERIE — la machine d'élevage du raft. Posée près de l'eau, elle fait
 * naître périodiquement des créatures marines PASSIVES (poissons du mod,
 * calamars) dans l'eau alentour, tant qu'elle est nourrie (kelp/herbes marines).
 * Clic droit avec des appâts = nourrir, main vide = état. Le vrai travail est
 * dans {@link HatcheryBlockEntity} (cadence lente, cap local, jamais d'hostiles).
 */
public class HatcheryBlock extends BlockWithEntity {

    public static final MapCodec<HatcheryBlock> CODEC = createCodec(HatcheryBlock::new);

    public HatcheryBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new HatcheryBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborNewItems.HATCHERY_BE) return null;
        return (w, p, s, be) -> ((HatcheryBlockEntity) be).tickServer();
    }

    /** un item est-il un appât d'écloserie ? */
    private static boolean isBait(ItemStack stack) {
        return stack.isOf(Items.KELP) || stack.isOf(Items.SEAGRASS) || stack.isOf(Items.DRIED_KELP);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof HatcheryBlockEntity be)) return ActionResult.PASS;

        var main = player.getMainHandStack();
        if (isBait(main)) {
            int accepted = be.addFuel(main.getCount());
            if (accepted <= 0) {
                player.sendMessage(Text.literal("§7🐟 Écloserie pleine ("
                        + HatcheryBlockEntity.FUEL_CAP + " appâts)."), true);
                return ActionResult.CONSUME;
            }
            if (!player.isCreative()) main.decrement(accepted);
            world.playSound(null, pos, SoundEvents.ENTITY_GENERIC_SPLASH,
                    SoundCategory.BLOCKS, 0.7f, 1.2f);
            player.sendMessage(Text.literal("§b🐟 §fÉcloserie nourrie §7— §f+" + accepted
                    + " §7appât(s) §8(" + be.fuel() + "/" + HatcheryBlockEntity.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        // main vide (ou autre item) : état courant
        String status = be.fuel() <= 0
                ? "§eveilleuse §8(1 éclosion sur " + HatcheryBlockEntity.IDLE_SLOWDOWN
                  + ", sans espèce rare — kelp / herbes marines pour accélérer)"
                : "§féclosion dans ~§b" + be.etaSeconds() + " s";
        player.sendMessage(Text.literal("§b🐟 Écloserie §7— appâts : §f" + be.fuel()
                + "§7/" + HatcheryBlockEntity.FUEL_CAP + " · " + status), true);
        if (player.isSneaking()) {
            gg.echelon.harbor.game.Notify.info(player, Text.literal("  §7Il lui faut de l'§fEAU §7dans les §b"
                    + HatcheryBlockEntity.RADIUS + " blocs §7alentour, et au plus §f"
                    + HatcheryBlockEntity.LOCAL_CAP + " §7créatures marines déjà présentes."));
        }
        return ActionResult.SUCCESS;
    }

    /** à la pose, l'écloserie DIT ce qu'elle fait et ce qu'il lui faut. */
    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient || !(placer instanceof PlayerEntity player)) return;
        gg.echelon.harbor.game.Notify.info(player, Text.literal("§b🐟 §fÉcloserie posée §7— elle fait naître des poissons "
                + "dans l'§feau§7 alentour (§b" + HatcheryBlockEntity.RADIUS + " blocs§7). "
                + "Elle tourne §een veilleuse§7 ; kelp / herbes marines = "
                + "§bplus vite et espèces rares§7."));
    }
}
