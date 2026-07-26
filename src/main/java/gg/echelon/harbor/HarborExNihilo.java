package gg.echelon.harbor;

import gg.echelon.harbor.block.CompostBarrelBlock;
import gg.echelon.harbor.block.CompostBarrelBlockEntity;
import gg.echelon.harbor.block.CrucibleBlock;
import gg.echelon.harbor.block.CrucibleBlockEntity;
import gg.echelon.harbor.block.SieveBlock;
import gg.echelon.harbor.block.SieveBlockEntity;
import gg.echelon.harbor.item.DustItem;
import gg.echelon.harbor.item.HammerItem;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;

import java.util.List;
import java.util.Map;

/**
 * EX NIHILO façon Harbor : tamis, marteaux, creusets, baril de compost,
 * cailloux. Tout partir de rien au milieu de l'océan.
 */
public final class HarborExNihilo {

    public static Block SIEVE;
    public static Item SIEVE_ITEM;
    public static BlockEntityType<SieveBlockEntity> SIEVE_BE;

    public static Block CRUCIBLE, WOOD_CRUCIBLE;
    public static Item CRUCIBLE_ITEM, WOOD_CRUCIBLE_ITEM;
    public static BlockEntityType<CrucibleBlockEntity> CRUCIBLE_BE;

    public static Block COMPOST_BARREL;
    public static Item COMPOST_BARREL_ITEM;
    public static BlockEntityType<CompostBarrelBlockEntity> COMPOST_BARREL_BE;

    public static Item HAMMER_WOOD, HAMMER_STONE, HAMMER_IRON, HAMMER_DIAMOND;
    public static Item DUST;
    public static Item PEBBLE_STONE, PEBBLE_ANDESITE, PEBBLE_DIORITE, PEBBLE_GRANITE;

    private HarborExNihilo() {}

    // ── entrée pondérée d'une table de tamis ─────────────────────────
    private record Drop(java.util.function.Supplier<Item> item, int weight, int min, int max) {
        Drop(java.util.function.Supplier<Item> item, int weight) { this(item, weight, 1, 1); }
    }

    private static Map<String, List<Drop>> TABLES;

    private static void buildTables() {
        TABLES = Map.of(
                "minecraft:dirt", List.of(
                        new Drop(() -> PEBBLE_STONE, 30, 1, 2),
                        new Drop(() -> PEBBLE_ANDESITE, 12),
                        new Drop(() -> PEBBLE_DIORITE, 12),
                        new Drop(() -> PEBBLE_GRANITE, 12),
                        new Drop(() -> Items.WHEAT_SEEDS, 20),
                        new Drop(() -> Items.MELON_SEEDS, 8),
                        new Drop(() -> Items.PUMPKIN_SEEDS, 8),
                        new Drop(() -> Items.BEETROOT_SEEDS, 8),
                        new Drop(() -> Items.POTATO, 6),
                        new Drop(() -> Items.CARROT, 6),
                        new Drop(() -> Items.SUGAR_CANE, 6),
                        new Drop(() -> Items.BONE_MEAL, 5)),
                "minecraft:gravel", List.of(
                        new Drop(() -> Items.FLINT, 30, 1, 2),
                        new Drop(() -> Items.IRON_NUGGET, 20, 1, 3),
                        new Drop(() -> Items.RAW_COPPER, 14),
                        new Drop(() -> Items.COAL, 14),
                        new Drop(() -> Items.GOLD_NUGGET, 10, 1, 2),
                        new Drop(() -> Items.LAPIS_LAZULI, 6, 1, 2),
                        new Drop(() -> Items.EMERALD, 2),
                        new Drop(() -> Items.DIAMOND, 1)),
                "minecraft:sand", List.of(
                        new Drop(() -> Items.CACTUS, 10),
                        new Drop(() -> Items.DEAD_BUSH, 6),
                        new Drop(() -> Items.KELP, 8),
                        new Drop(() -> Items.CLAY_BALL, 14, 1, 2),
                        new Drop(() -> Items.REDSTONE, 12, 1, 2),
                        new Drop(() -> Items.IRON_NUGGET, 14, 1, 2),
                        new Drop(() -> Items.GOLD_NUGGET, 12, 1, 2),
                        new Drop(() -> Items.GLOWSTONE_DUST, 6),
                        new Drop(() -> Items.PRISMARINE_SHARD, 4),
                        new Drop(() -> Items.SEA_PICKLE, 3)),
                "minecraft:soul_sand", List.of(
                        new Drop(() -> Items.QUARTZ, 28, 1, 2),
                        new Drop(() -> Items.NETHER_WART, 12),
                        new Drop(() -> Items.BONE, 12),
                        new Drop(() -> Items.GOLD_NUGGET, 10, 1, 2),
                        new Drop(() -> Items.GLOWSTONE_DUST, 8),
                        new Drop(() -> Items.GHAST_TEAR, 2)),
                "harbor:dust", List.of(
                        new Drop(() -> Items.BONE_MEAL, 25, 1, 2),
                        new Drop(() -> Items.REDSTONE, 15, 1, 2),
                        new Drop(() -> Items.CLAY_BALL, 15),
                        new Drop(() -> Items.GLOWSTONE_DUST, 10),
                        new Drop(() -> Items.GUNPOWDER, 10),
                        new Drop(() -> Items.BLAZE_POWDER, 3)));
    }

    /** l'item peut-il être tamisé ? */
    public static boolean siftable(Item item) {
        return TABLES.containsKey(Registries.ITEM.getId(item).toString());
    }

    /** fin de tamisage : 1-2 tirages pondérés, rangés dans les SLOTS DE SORTIE
     *  du tamis (reliquat au sol si la grille est pleine), puis reset. */
    public static void finishSieve(World world, net.minecraft.util.math.BlockPos pos, SieveBlockEntity be) {
        List<Drop> table = TABLES.get(be.material);
        be.material = "";
        be.progress = 0;
        be.markDirty();
        if (table == null) return;
        Random rng = world.random;
        int rolls = 1 + (rng.nextFloat() < 0.4f ? 1 : 0);
        for (int i = 0; i < rolls; i++) {
            Drop d = pick(table, rng);
            int n = d.min() + rng.nextInt(d.max() - d.min() + 1);
            ItemStack rest = be.deposit(new ItemStack(d.item().get(), n));
            if (!rest.isEmpty()) {
                world.spawnEntity(new ItemEntity(world, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, rest));
            }
        }
        world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.8f, 0.9f);
    }

    private static Drop pick(List<Drop> table, Random rng) {
        int total = 0;
        for (Drop d : table) total += d.weight();
        int r = rng.nextInt(total);
        for (Drop d : table) { r -= d.weight(); if (r < 0) return d; }
        return table.get(0);
    }

    // ── chaîne du marteau : cobble→gravel→sand→dust ──────────────────
    private static Item hammerResult(Block broken) {
        if (broken == Blocks.COBBLESTONE || broken == Blocks.STONE
                || broken == Blocks.COBBLED_DEEPSLATE) return Items.GRAVEL;
        if (broken == Blocks.GRAVEL) return Items.SAND;
        if (broken == Blocks.SAND) return DUST;
        return null;
    }

    public static void init() {
        // ── tamis ─────────────────────────────────────────────────────
        SIEVE = Registry.register(Registries.BLOCK, id("sieve"),
                new SieveBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        SIEVE_ITEM = Registry.register(Registries.ITEM, id("sieve"),
                new BlockItem(SIEVE, new Item.Settings()));
        SIEVE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("sieve"),
                FabricBlockEntityTypeBuilder.create(SieveBlockEntity::new, SIEVE).build());

        // ── creusets ──────────────────────────────────────────────────
        CRUCIBLE = Registry.register(Registries.BLOCK, id("crucible"),
                new CrucibleBlock(AbstractBlock.Settings.create()
                        .strength(2.0f).sounds(BlockSoundGroup.STONE).nonOpaque()
                        .luminance(s -> s.get(CrucibleBlock.LEVEL) * 3), false));
        CRUCIBLE_ITEM = Registry.register(Registries.ITEM, id("crucible"),
                new BlockItem(CRUCIBLE, new Item.Settings()));
        WOOD_CRUCIBLE = Registry.register(Registries.BLOCK, id("wood_crucible"),
                new CrucibleBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.WOOD).nonOpaque(), true));
        WOOD_CRUCIBLE_ITEM = Registry.register(Registries.ITEM, id("wood_crucible"),
                new BlockItem(WOOD_CRUCIBLE, new Item.Settings()));
        CRUCIBLE_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("crucible"),
                FabricBlockEntityTypeBuilder.create(CrucibleBlockEntity::new, CRUCIBLE, WOOD_CRUCIBLE).build());

        // ── baril de compost ──────────────────────────────────────────
        COMPOST_BARREL = Registry.register(Registries.BLOCK, id("compost_barrel"),
                new CompostBarrelBlock(AbstractBlock.Settings.create()
                        .strength(1.2f).sounds(BlockSoundGroup.WOOD).nonOpaque()));
        COMPOST_BARREL_ITEM = Registry.register(Registries.ITEM, id("compost_barrel"),
                new BlockItem(COMPOST_BARREL, new Item.Settings()));
        COMPOST_BARREL_BE = Registry.register(Registries.BLOCK_ENTITY_TYPE, id("compost_barrel"),
                FabricBlockEntityTypeBuilder.create(CompostBarrelBlockEntity::new, COMPOST_BARREL).build());

        // ── marteaux ──────────────────────────────────────────────────
        HAMMER_WOOD = Registry.register(Registries.ITEM, id("hammer_wood"),
                new HammerItem(new Item.Settings().maxCount(1).maxDamage(64), 0));
        HAMMER_STONE = Registry.register(Registries.ITEM, id("hammer_stone"),
                new HammerItem(new Item.Settings().maxCount(1).maxDamage(132), 1));
        HAMMER_IRON = Registry.register(Registries.ITEM, id("hammer_iron"),
                new HammerItem(new Item.Settings().maxCount(1).maxDamage(251), 2));
        HAMMER_DIAMOND = Registry.register(Registries.ITEM, id("hammer_diamond"),
                new HammerItem(new Item.Settings().maxCount(1).maxDamage(1562), 3));

        // ── poudre + cailloux ─────────────────────────────────────────
        DUST = Registry.register(Registries.ITEM, id("dust"), new DustItem(new Item.Settings()));
        PEBBLE_STONE = Registry.register(Registries.ITEM, id("pebble_stone"), new Item(new Item.Settings()));
        PEBBLE_ANDESITE = Registry.register(Registries.ITEM, id("pebble_andesite"), new Item(new Item.Settings()));
        PEBBLE_DIORITE = Registry.register(Registries.ITEM, id("pebble_diorite"), new Item(new Item.Settings()));
        PEBBLE_GRANITE = Registry.register(Registries.ITEM, id("pebble_granite"), new Item(new Item.Settings()));

        buildTables();

        // conversion du marteau à la casse (annule la casse vanilla, drop converti)
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, be) -> {
            if (world.isClient || player.isCreative()) return true;
            ItemStack held = player.getMainHandStack();
            if (!(held.getItem() instanceof HammerItem hammer)) return true;
            Item result = hammerResult(state.getBlock());
            if (result == null) return true;
            world.breakBlock(pos, false, player);
            int count = 1 + (world.random.nextFloat() < hammer.doubleChance() ? 1 : 0);
            world.spawnEntity(new ItemEntity(world, pos.getX() + 0.5, pos.getY() + 0.3, pos.getZ() + 0.5,
                    new ItemStack(result, count)));
            held.damage(1, player, EquipmentSlot.MAINHAND);
            world.playSound(null, pos, SoundEvents.BLOCK_GRAVEL_BREAK, SoundCategory.BLOCKS, 0.9f, 0.8f);
            return false;
        });

        // onglet créatif ⚓ Harbor existant
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(SIEVE_ITEM);
            entries.add(HAMMER_WOOD);
            entries.add(HAMMER_STONE);
            entries.add(HAMMER_IRON);
            entries.add(HAMMER_DIAMOND);
            entries.add(DUST);
            entries.add(PEBBLE_STONE);
            entries.add(PEBBLE_ANDESITE);
            entries.add(PEBBLE_DIORITE);
            entries.add(PEBBLE_GRANITE);
            entries.add(CRUCIBLE_ITEM);
            entries.add(WOOD_CRUCIBLE_ITEM);
            entries.add(COMPOST_BARREL_ITEM);
        });
    }

    private static Identifier id(String path) { return Identifier.of(Harbor.MOD_ID, path); }
}
