package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import gg.echelon.harbor.HarborAquaFarms;
import gg.echelon.harbor.game.AquaFarmGuide;
import gg.echelon.harbor.game.Jobs;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * FAMILLE DES FERMES AQUATIQUES — même esprit que {@link SeaPlanterBlock}
 * (culture dans le NBT du bloc, croissance interne, récolte clic droit,
 * replante auto), déclinée en trois plateformes spécialisées :
 * <ul>
 *   <li><b>Verger flottant</b> (pousses / baies → pommes, baies) ;</li>
 *   <li><b>Bac à canne</b> (canne à sucre, bambou) ;</li>
 *   <li><b>Parc à algues</b> (kelp, herbes marines, cornichons de mer —
 *       pousse plus vite au contact de l'eau).</li>
 * </ul>
 * Récolte = XP AGRICULTEUR via le hook public {@link Jobs#addXp}, avec la
 * chance de double récolte du métier ({@link Jobs#doubleCropChance}).
 */
public class AquaFarmBlock extends BlockWithEntity {

    public enum Kind { ORCHARD, CANE, KELP }

    public static final MapCodec<AquaFarmBlock> CODEC = createCodec(s -> new AquaFarmBlock(s, Kind.ORCHARD));
    private static final VoxelShape SHAPE = createCuboidShape(0, 0, 0, 16, 12, 16);

    public final Kind kind;

    public AquaFarmBlock(Settings settings, Kind kind) {
        super(settings);
        this.kind = kind;
    }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new AquaFarmBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == HarborAquaFarms.AQUA_FARM_BE
                ? (w, p, s, be) -> AquaFarmBlockEntity.tick(w, p, s, (AquaFarmBlockEntity) be)
                : null;
    }

    /** la bouture est-elle plantable dans CE bac ? */
    public boolean plantable(Item item) {
        return switch (kind) {
            case ORCHARD -> item == Items.OAK_SAPLING || item == Items.BIRCH_SAPLING
                    || item == Items.CHERRY_SAPLING || item == Items.SWEET_BERRIES;
            case CANE -> item == Items.SUGAR_CANE || item == Items.BAMBOO;
            case KELP -> item == Items.KELP || item == Items.SEAGRASS || item == Items.SEA_PICKLE;
        };
    }

    /** consigne affichée quand la main ne porte pas la bonne bouture. */
    public String plantHint() {
        return switch (kind) {
            case ORCHARD -> "§7Plante une pousse (chêne, bouleau, cerisier) ou des baies sucrées.";
            case CANE -> "§7Plante de la canne à sucre ou du bambou.";
            case KELP -> "§7Plante du kelp, des herbes marines ou un cornichon de mer.";
        };
    }

    /** drops de récolte mûre (la bouture est CONSERVÉE = replante auto). */
    public static List<ItemStack> harvestDrops(String cropId, net.minecraft.util.math.random.Random rnd) {
        List<ItemStack> out = new ArrayList<>(2);
        switch (cropId) {
            case "minecraft:oak_sapling", "minecraft:birch_sapling" -> {
                out.add(new ItemStack(Items.APPLE, 2));
                if (rnd.nextFloat() < 0.15f) out.add(new ItemStack(
                        cropId.contains("birch") ? Items.BIRCH_SAPLING : Items.OAK_SAPLING, 1));
            }
            case "minecraft:cherry_sapling" -> {
                out.add(new ItemStack(Items.APPLE, 2));
                if (rnd.nextFloat() < 0.10f) out.add(new ItemStack(Items.CHERRY_SAPLING, 1));
            }
            case "minecraft:sweet_berries" -> out.add(new ItemStack(Items.SWEET_BERRIES, 3));
            case "minecraft:sugar_cane" -> out.add(new ItemStack(Items.SUGAR_CANE, 3));
            case "minecraft:bamboo" -> out.add(new ItemStack(Items.BAMBOO, 4));
            case "minecraft:kelp" -> out.add(new ItemStack(Items.KELP, 4));
            case "minecraft:seagrass" -> out.add(new ItemStack(Items.SEAGRASS, 3));
            case "minecraft:sea_pickle" -> out.add(new ItemStack(Items.SEA_PICKLE, 2));
            default -> { }
        }
        return out;
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (!world.isClient && placer instanceof ServerPlayerEntity sp) AquaFarmGuide.onAquaPlaced(sp);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof AquaFarmBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // sneak + clic : récupérer la bouture, vider le bac
        if (player.isSneaking() && !be.crop.isEmpty()) {
            give(player, new ItemStack(Registries.ITEM.get(Identifier.of(be.crop)), 1));
            be.crop = "";
            be.growth = 0;
            be.sync();
            world.playSound(null, pos, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 0.8f, 1.1f);
            player.sendMessage(Text.literal("§7Bouture récupérée."), true);
            return ActionResult.SUCCESS;
        }

        if (be.crop.isEmpty()) {
            if (!plantable(hand.getItem())) {
                player.sendMessage(Text.literal(plantHint()), true);
                return ActionResult.SUCCESS;
            }
            be.crop = Registries.ITEM.getId(hand.getItem()).toString();
            be.growth = 0;
            be.sync();
            if (!player.getAbilities().creativeMode) hand.decrement(1);
            world.playSound(null, pos, SoundEvents.ITEM_CROP_PLANT, SoundCategory.BLOCKS, 0.9f, 1f);
            player.sendMessage(Text.literal("§a🌱 Planté ! La mer s'occupe du reste."), true);
            return ActionResult.SUCCESS;
        }

        if (be.growth >= 100) {
            boolean twice = player instanceof ServerPlayerEntity sp
                    && world.random.nextFloat() < Jobs.doubleCropChance(sp.getUuid());
            for (ItemStack drop : harvestDrops(be.crop, world.random)) {
                if (twice) drop.setCount(drop.getCount() * 2);
                net.minecraft.block.Block.dropStack(world, pos.up(), drop);
            }
            be.growth = 0;   // la bouture reste plantée = replante auto
            be.sync();
            if (player instanceof ServerPlayerEntity sp) Jobs.addXp(sp, Jobs.Job.AGRICULTEUR, 5);
            world.playSound(null, pos, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 1f, 1f);
            player.sendMessage(Text.literal(twice
                    ? "§a🌾 Récolte DOUBLE (agriculteur) — replanté automatiquement."
                    : "§a🌾 Récolté — replanté automatiquement."), true);
        } else {
            player.sendMessage(Text.literal("§a🌱 Pousse : " + be.growth + " %"), true);
        }
        return ActionResult.SUCCESS;
    }

    private static void give(PlayerEntity player, ItemStack stack) {
        if (!player.giveItemStack(stack)) player.dropItem(stack, false);
    }
}
