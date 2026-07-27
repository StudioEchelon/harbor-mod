package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborFisher;
import gg.echelon.harbor.game.Fishing;
import gg.echelon.harbor.item.BaitItem;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * NASSE — piège à poissons passif du PÊCHEUR (niveau 20 pour la POSER, verrou
 * sur {@code GatedBlockItem}). Posée dans/contre l'eau, elle pêche toute seule :
 * <ul>
 *   <li><b>appâtée</b> (clic droit avec un appât, jusqu'à 16) : ~1 prise/50 s
 *       sur la table Harbor biaisée par l'appât, 1 appât consommé par prise ;</li>
 *   <li><b>sans appât</b> : ~1 prise/2 min, prises communes uniquement ;</li>
 *   <li>cale de 8 prises max — clic droit main vide pour tout récupérer
 *       (5 XP pêcheur par prise, plafonné, crédité au ramasseur).</li>
 * </ul>
 * Le vrai travail est dans {@link FishTrapBlockEntity}.
 */
public class FishTrapBlock extends BlockWithEntity {

    public static final MapCodec<FishTrapBlock> CODEC = createCodec(FishTrapBlock::new);

    public FishTrapBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new FishTrapBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborFisher.FISH_TRAP_BE) return null;
        return (w, p, s, be) -> ((FishTrapBlockEntity) be).tickServer();
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof FishTrapBlockEntity be)
                || !(player instanceof ServerPlayerEntity pl)) return ActionResult.PASS;

        ItemStack held = pl.getMainHandStack();
        if (held.getItem() instanceof BaitItem bi) {          // ── APPÂTER ──
            int taken = be.loadBait(bi.bait(), held.getCount());
            if (taken > 0) {
                held.decrement(taken);
                world.playSound(null, pos, SoundEvents.ENTITY_FISHING_BOBBER_SPLASH,
                        SoundCategory.BLOCKS, 0.6f, 1.3f);
                pl.sendMessage(Text.literal("🪤 Nasse appâtée : " + be.baitLoaded() + "/"
                        + FishTrapBlockEntity.BAIT_CAP).styled(s -> s.withColor(0x5AC8E6)), true);
            } else {
                pl.sendMessage(Text.literal("La nasse est déjà pleine d'appâts")
                        .styled(s -> s.withColor(0x9AB8D0)), true);
            }
            return ActionResult.SUCCESS;
        }

        if (be.stored() > 0) {                                // ── RÉCOLTER ──
            be.collect(pl);
            return ActionResult.SUCCESS;
        }
        Fishing.Bait b = be.bait();
        pl.sendMessage(Text.literal("🪤 Nasse vide — " + (b != null
                        ? be.baitLoaded() + " × " + b.label
                        : "sans appât (prises communes, plus lent)"))
                .styled(s -> s.withColor(0x9AB8D0)), true);
        return ActionResult.SUCCESS;
    }
}
