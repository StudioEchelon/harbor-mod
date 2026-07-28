package gg.echelon.harbor.item;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

/**
 * CARTE AU TRÉSOR (Sea of Thieves) : premier clic = la carte s'anime et fixe
 * un point à 120-260 blocs. Ensuite chaque clic donne cap + distance.
 * À moins de 10 blocs : le clic DÉTERRE le coffre — gerbe de sable, gros loot,
 * dont le Coffre d'or à revendre sur HarborOS.
 */
public class TreasureMapItem extends Item {

    public TreasureMapItem(Settings settings) { super(settings); }

    private static final String[] DIRS = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        ServerPlayerEntity pl = (ServerPlayerEntity) user;
        ServerWorld sw = (ServerWorld) world;

        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        NbtCompound tag = nc == null ? new NbtCompound() : nc.copyNbt();

        if (!tag.contains("tx")) {   // la carte prend vie
            double a = world.random.nextDouble() * Math.PI * 2;
            double d = 120 + world.random.nextDouble() * 140;
            tag.putInt("tx", (int) (pl.getX() + Math.cos(a) * d));
            tag.putInt("tz", (int) (pl.getZ() + Math.sin(a) * d));
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(tag));
            gg.echelon.harbor.game.Notify.info(pl, Text.literal("§6🗺 L'encre s'anime… un ✕ apparaît sur la carte."));
            world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BOOK_PAGE_TURN,
                    SoundCategory.PLAYERS, 1f, 0.8f);
            return TypedActionResult.success(stack);
        }

        int tx = tag.getInt("tx"), tz = tag.getInt("tz");
        double dx = tx - pl.getX(), dz = tz - pl.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);

        if (dist > 10) {   // cap + distance
            double ang = Math.toDegrees(Math.atan2(dx, -dz));   // 0 = nord
            int oct = ((int) Math.round(((ang % 360) + 360) % 360 / 45)) % 8;
            pl.sendMessage(Text.literal("§6🗺 Le trésor est au §e" + DIRS[oct]
                    + "§6 — §f" + (int) dist + " m"), true);
            world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BOOK_PAGE_TURN,
                    SoundCategory.PLAYERS, 0.7f, 1.1f);
            return TypedActionResult.success(stack);
        }

        // ✕ — ON DÉTERRE
        int top = sw.getTopY(Heightmap.Type.MOTION_BLOCKING, tx, tz);
        BlockPos chestPos = new BlockPos(tx, top, tz);
        sw.setBlockState(chestPos, Blocks.CHEST.getDefaultState(), 3);
        if (sw.getBlockEntity(chestPos) instanceof ChestBlockEntity ch) {
            var rnd = sw.random;
            // PHASE 3 : le Butin doré devient un CARGO (valeur scellée serveur +
            // faction CARTOGRAPHES) — à ramener au Comptoir, no-TP en le portant.
            ItemStack treasure = new ItemStack(HarborBlocks.GOLDEN_TREASURE, 1 + rnd.nextInt(2));
            gg.echelon.harbor.game.Cargo.sealTreasure(treasure, rnd);
            ch.setStack(9, treasure);
            ch.setStack(11, new ItemStack(Items.GOLD_INGOT, 4 + rnd.nextInt(5)));
            ch.setStack(13, new ItemStack(Items.EMERALD, 3 + rnd.nextInt(5)));
            ch.setStack(15, new ItemStack(HarborBlocks.ECHELONIUM, 1 + rnd.nextInt(3)));
            if (rnd.nextFloat() < 0.35f) ch.setStack(17, new ItemStack(HarborBlocks.RUM_BOTTLE, 2));
            if (rnd.nextFloat() < 0.20f) ch.setStack(4, new ItemStack(HarborBlocks.ZIRCON_INGOT, 1));
        }
        sw.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, tx + 0.5, top + 0.6, tz + 0.5,
                20, 0.5, 0.5, 0.5, 0.02);
        sw.spawnParticles(ParticleTypes.CLOUD, tx + 0.5, top + 0.8, tz + 0.5, 24, 0.7, 0.5, 0.7, 0.06);
        sw.spawnParticles(ParticleTypes.TOTEM_OF_UNDYING, tx + 0.5, top + 1, tz + 0.5,
                40, 0.6, 0.8, 0.6, 0.25);
        world.playSound(null, chestPos, SoundEvents.BLOCK_SAND_BREAK, SoundCategory.BLOCKS, 1.3f, 0.7f);
        world.playSound(null, chestPos, SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.BLOCKS, 1f, 1.1f);
        gg.echelon.harbor.game.Notify.info(pl, Text.literal("§6✕ LE TRÉSOR ! §fLe coffre émerge devant toi."));
        // avance les contrats CARTOGRAPHE (TREASURE) du registre des voyages
        gg.echelon.harbor.game.Voyages.onTreasure(pl, tx, tz);
        stack.decrement(1);
        return TypedActionResult.success(stack);
    }
}
