package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborArmor;
import gg.echelon.harbor.HarborNewItems;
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
 * Le PHARE D'OMBRE — tour de deepslate de ~4 blocs rendue par le BER (socle
 * gravé, fût veiné d'améthyste, cage à cristal violet). Il ne vise personne :
 * il pose une nappe d'ombre de {@link DarkBeaconBlockEntity#RADIUS} blocs qui
 * draine, ralentit, empêche de se soigner et retient les fuyards. Toute la
 * mécanique (et la justification de sa complémentarité avec le phare lumineux)
 * est dans {@link DarkBeaconBlockEntity}.
 *
 * <p>Luminance volontairement TRÈS basse (3) : le phare lumineux éclaire le
 * radeau, celui-ci l'assombrit. Deux blocs qu'on ne confond pas de loin.
 */
public class DarkBeaconBlock extends BlockWithEntity {

    public static final MapCodec<DarkBeaconBlock> CODEC = createCodec(DarkBeaconBlock::new);

    /** socle plein + fût 10×10 + cage à cristal 12×12 (~4 blocs de haut). */
    private static final VoxelShape SHAPE = VoxelShapes.union(
            createCuboidShape(0, 0, 0, 16, 16, 16),      // socle gravé
            createCuboidShape(3, 16, 3, 13, 51, 13),     // fût
            createCuboidShape(2, 51, 2, 14, 66, 14));    // cage + cristal

    public DarkBeaconBlock(Settings settings) { super(settings); }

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
        return new DarkBeaconBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        if (world.isClient || type != HarborNewItems.DARK_BEACON_BE) return null;
        return (w, p, s, be) -> ((DarkBeaconBlockEntity) be).tickServer();
    }

    /**
     * Combustible SOMBRE (rien de flamboyant : le phare lumineux prend la
     * poudre de blaze, celui-ci prend ce qui vient des profondeurs).
     * Renvoie la valeur en unités de réserve, 0 si l'item ne convient pas.
     */
    public static int fuelValue(ItemStack stack) {
        if (stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL)) return 1;
        if (HarborArmor.ABYSS_BONE != null && stack.isOf(HarborArmor.ABYSS_BONE)) return 2;
        if (stack.isOf(Items.GHAST_TEAR)) return 4;
        // brut marin : ça vient bien du fond de la mer, et ça brûle longtemps
        if (HarborNewItems.MARINE_OIL != null && stack.isOf(HarborNewItems.MARINE_OIL)) return 4;
        return 0;
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player,
                                 BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof DarkBeaconBlockEntity be)) return ActionResult.PASS;

        ItemStack main = player.getMainHandStack();
        int unit = fuelValue(main);
        if (unit > 0) {
            // on n'insère que ce qui rentre : nb d'items × valeur, plafonné
            int room = DarkBeaconBlockEntity.FUEL_CAP - be.fuel();
            int items = Math.min(main.getCount(), Math.max(0, (room + unit - 1) / unit));
            int accepted = items > 0 ? be.addFuel(items * unit) : 0;
            if (accepted <= 0) {
                player.sendMessage(Text.literal("§8🕳 §7Phare d'ombre saturé ("
                        + DarkBeaconBlockEntity.FUEL_CAP + " unités)."), true);
                return ActionResult.CONSUME;
            }
            if (!player.isCreative()) main.decrement(items);
            world.playSound(null, pos, SoundEvents.BLOCK_SCULK_CATALYST_BLOOM,
                    SoundCategory.BLOCKS, 0.7f, 0.7f);
            player.sendMessage(Text.literal("§5🕳 §fPhare d'ombre nourri §7— §f+" + accepted
                    + " §7unité(s) §8(" + be.fuel() + "/" + DarkBeaconBlockEntity.FUEL_CAP + ")"), true);
            return ActionResult.CONSUME;
        }

        // main vide (ou autre item) : état courant, jamais silencieux
        String status = be.fuel() <= 0
                ? "§8veilleuse §7(charbon / os des abysses / larme de ghast)"
                : be.victims() > 0
                    ? "§5nappe active §7— §f" + be.victims() + " §7hostile(s) drainé(s)"
                    : "§fnappe déployée, rien à drainer";
        player.sendMessage(Text.literal("§5🕳 Phare d'ombre §7— réserve : §f" + be.fuel()
                + "§7/" + DarkBeaconBlockEntity.FUEL_CAP + " · rayon §f"
                + DarkBeaconBlockEntity.RADIUS + " §7· " + status), true);
        return ActionResult.SUCCESS;
    }
}
