package gg.echelon.harbor.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

import java.util.List;

/**
 * BAC DE CULTURE FLOTTANT AUTONOME : la culture vit dans le NBT du bloc
 * ({CropItem, Growth}) → elle voyage avec le raft. Clic droit graine = planter
 * (blé, carotte, patate, betterave, melon, citrouille, nether wart), clic
 * droit mûr = récolter + replante auto, sneak+clic = récupérer la graine.
 */
public class SeaPlanterBlock extends BlockWithEntity {

    public static final MapCodec<SeaPlanterBlock> CODEC = createCodec(SeaPlanterBlock::new);
    private static final VoxelShape SHAPE = createCuboidShape(0, 0, 0, 16, 10, 16);

    public SeaPlanterBlock(Settings settings) { super(settings); }

    @Override protected MapCodec<? extends BlockWithEntity> getCodec() { return CODEC; }
    @Override protected BlockRenderType getRenderType(BlockState state) { return BlockRenderType.MODEL; }

    @Override
    protected VoxelShape getOutlineShape(BlockState state, net.minecraft.world.BlockView world,
                                         BlockPos pos, ShapeContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return new SeaPlanterBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state,
                                                                  BlockEntityType<T> type) {
        return type == gg.echelon.harbor.HarborBlocks.SEA_PLANTER_BE
                ? (w, p, s, be) -> SeaPlanterBlockEntity.tick(w, p, s, (SeaPlanterBlockEntity) be)
                : null;
    }

    /** la graine est-elle plantable ici ? */
    public static boolean plantable(Item item) {
        return item == Items.WHEAT_SEEDS || item == Items.CARROT || item == Items.POTATO
                || item == Items.BEETROOT_SEEDS || item == Items.MELON_SEEDS
                || item == Items.PUMPKIN_SEEDS || item == Items.NETHER_WART;
    }

    /** drops de récolte mûre (la graine plantée est CONSERVÉE = replante auto). */
    public static List<ItemStack> harvestDrops(String cropId) {
        return switch (cropId) {
            case "minecraft:wheat_seeds" -> List.of(new ItemStack(Items.WHEAT, 1), new ItemStack(Items.WHEAT_SEEDS, 1));
            case "minecraft:carrot" -> List.of(new ItemStack(Items.CARROT, 2));
            case "minecraft:potato" -> List.of(new ItemStack(Items.POTATO, 2));
            case "minecraft:beetroot_seeds" -> List.of(new ItemStack(Items.BEETROOT, 1), new ItemStack(Items.BEETROOT_SEEDS, 1));
            case "minecraft:melon_seeds" -> List.of(new ItemStack(Items.MELON_SLICE, 4));
            case "minecraft:pumpkin_seeds" -> List.of(new ItemStack(Items.PUMPKIN, 1));
            case "minecraft:nether_wart" -> List.of(new ItemStack(Items.NETHER_WART, 2));
            default -> List.of();
        };
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state,
                         net.minecraft.entity.LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (!world.isClient && placer instanceof net.minecraft.server.network.ServerPlayerEntity sp) {
            gg.echelon.harbor.game.AquaFarmGuide.onAquaPlaced(sp);
        }
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (!(world.getBlockEntity(pos) instanceof SeaPlanterBlockEntity be)) return ActionResult.PASS;
        ItemStack hand = player.getMainHandStack();

        // sneak + clic : récupérer la graine, vider le bac
        if (player.isSneaking() && !be.crop.isEmpty()) {
            give(player, new ItemStack(Registries.ITEM.get(Identifier.of(be.crop)), 1));
            be.crop = "";
            be.growth = 0;
            be.sync();
            world.playSound(null, pos, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 0.8f, 1.1f);
            player.sendMessage(Text.literal("§7Graine récupérée."), true);
            return ActionResult.SUCCESS;
        }

        if (be.crop.isEmpty()) {
            if (!plantable(hand.getItem())) {
                player.sendMessage(Text.literal("§7Plante des graines : blé, carotte, patate, betterave, melon, citrouille, nether wart."), true);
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
            for (ItemStack drop : harvestDrops(be.crop)) {
                net.minecraft.block.Block.dropStack(world, pos.up(), drop);
            }
            be.growth = 0;   // la graine reste plantée = replante auto
            be.sync();
            world.playSound(null, pos, SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 1f, 1f);
            player.sendMessage(Text.literal("§a🌾 Récolté — replanté automatiquement."), true);
        } else {
            player.sendMessage(Text.literal("§a🌱 Pousse : " + be.growth + " %"), true);
        }
        return ActionResult.SUCCESS;
    }

    /**
     * même logique plant/récolte, mais sur le NBT EMBARQUÉ d'un planteur en
     * voyage (raft-entité) — la culture ne pousse pas en mer, mais on peut
     * planter et récolter ce qui était mûr au départ.
     */
    public static void interactNbt(net.minecraft.server.network.ServerPlayerEntity pl, NbtCompound nbt) {
        String crop = nbt.getString("CropItem");
        int growth = nbt.getInt("Growth");
        ItemStack hand = pl.getMainHandStack();

        if (crop.isEmpty()) {
            if (!plantable(hand.getItem())) {
                pl.sendMessage(Text.literal("§7Plante des graines : blé, carotte, patate, betterave, melon, citrouille, nether wart."), true);
                return;
            }
            nbt.putString("CropItem", Registries.ITEM.getId(hand.getItem()).toString());
            nbt.putInt("Growth", 0);
            if (!pl.getAbilities().creativeMode) hand.decrement(1);
            pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.ITEM_CROP_PLANT, SoundCategory.BLOCKS, 0.9f, 1f);
            pl.sendMessage(Text.literal("§a🌱 Planté ! (poussera à l'ancre)"), true);
            return;
        }
        if (pl.isSneaking()) {
            give(pl, new ItemStack(Registries.ITEM.get(Identifier.of(crop)), 1));
            nbt.putString("CropItem", "");
            nbt.putInt("Growth", 0);
            pl.sendMessage(Text.literal("§7Graine récupérée."), true);
            return;
        }
        if (growth >= 100) {
            for (ItemStack drop : harvestDrops(crop)) give(pl, drop);
            nbt.putInt("Growth", 0);
            pl.getServerWorld().playSound(null, pl.getBlockPos(), SoundEvents.BLOCK_CROP_BREAK, SoundCategory.BLOCKS, 1f, 1f);
            pl.sendMessage(Text.literal("§a🌾 Récolté — replanté automatiquement."), true);
        } else {
            pl.sendMessage(Text.literal("§a🌱 Pousse : " + growth + " % §7(en pause pendant le voyage)"), true);
        }
    }

    private static void give(PlayerEntity player, ItemStack stack) {
        if (!player.giveItemStack(stack)) player.dropItem(stack, false);
    }
}
