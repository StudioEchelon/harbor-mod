package gg.echelon.harbor;

import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.item.AxeItem;
import net.minecraft.item.BlockItem;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.PickaxeItem;
import net.minecraft.item.ShovelItem;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Les 5 gemmes du fond marin : Larimar, Rhodonite, Malachite, Ambre, Sphène.
 * Chaque set = minerai + bloc + brut + gemme + outils + armure, avec un
 * petit bonus d'ensemble géré par {@link HarborOreEffects}.
 */
public final class HarborOres {

    /** Un set complet enregistré, pour itérer facilement ailleurs. */
    public record OreSet(String id, Block ore, Block block, Item raw, Item gem,
                         Item sword, Item pickaxe, Item axe, Item shovel, Item hoe,
                         Item helmet, Item chestplate, Item leggings, Item boots,
                         RegistryEntry<ArmorMaterial> armorMat) {}

    public static final List<OreSet> SETS = new ArrayList<>();

    public static OreSet LARIMAR, RHODONITE, MALACHITE, AMBER, SPHENE;

    private HarborOres() {}

    /** ToolMaterial custom : simple record, tout est paramétrable. */
    private record OreToolMaterial(int durability, float speed, float attackDamage,
                                   int enchantability, Item repair) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_IRON_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.ofItems(repair); }
    }

    public static void init() {
        // durabilité / vitesse / dégâts / enchantabilité : échelonnés autour du fer
        LARIMAR   = register("larimar",   420, 6.5f, 2.5f, 16, new int[]{2, 5, 7, 3}, 1.5f, 26);
        RHODONITE = register("rhodonite", 350, 6.0f, 2.0f, 14, new int[]{2, 5, 6, 2}, 1.0f, 22);
        MALACHITE = register("malachite", 520, 7.0f, 2.0f, 12, new int[]{2, 5, 6, 2}, 1.0f, 24);
        AMBER     = register("amber",     280, 5.5f, 1.5f, 22, new int[]{1, 4, 5, 2}, 0.5f, 18);
        SPHENE    = register("sphene",    450, 6.5f, 2.5f, 34, new int[]{2, 5, 7, 3}, 1.5f, 26);   // enchantabilité très haute

        // onglet créatif Harbor existant
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            for (OreSet s : SETS) {
                entries.add(s.ore().asItem());
                entries.add(s.block().asItem());
                entries.add(s.raw());
                entries.add(s.gem());
                entries.add(s.sword());
                entries.add(s.pickaxe());
                entries.add(s.axe());
                entries.add(s.shovel());
                entries.add(s.hoe());
                entries.add(s.helmet());
                entries.add(s.chestplate());
                entries.add(s.leggings());
                entries.add(s.boots());
            }
        });
    }

    private static OreSet register(String id, int durability, float speed, float dmg,
                                   int ench, int[] prot, float toughness, int armorDurabilityMult) {
        // ── bloc de minerai + bloc de stockage ────────────────────────
        Block ore = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, id + "_ore"),
                new Block(AbstractBlock.Settings.create().strength(3.5f)
                        .sounds(BlockSoundGroup.STONE).requiresTool()));
        Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id + "_ore"),
                new BlockItem(ore, new Item.Settings()));

        Block block = Registry.register(Registries.BLOCK,
                Identifier.of(Harbor.MOD_ID, id + "_block"),
                new Block(AbstractBlock.Settings.create().strength(4.0f)
                        .sounds(BlockSoundGroup.METAL).requiresTool()));
        Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id + "_block"),
                new BlockItem(block, new Item.Settings()));

        // ── items : brut (fond au four) + gemme ───────────────────────
        Item raw = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, "raw_" + id), new Item(new Item.Settings()));
        Item gem = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id), new Item(new Item.Settings()));

        // ── outils ────────────────────────────────────────────────────
        ToolMaterial mat = new OreToolMaterial(durability, speed, dmg, ench, gem);
        Item sword = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id + "_sword"),
                new SwordItem(mat, new Item.Settings()
                        .attributeModifiers(SwordItem.createAttributeModifiers(mat, 3, -2.4f))));
        Item pickaxe = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id + "_pickaxe"),
                new PickaxeItem(mat, new Item.Settings()
                        .attributeModifiers(PickaxeItem.createAttributeModifiers(mat, 1.0f, -2.8f))));
        Item axe = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id + "_axe"),
                new AxeItem(mat, new Item.Settings()
                        .attributeModifiers(AxeItem.createAttributeModifiers(mat, 6.0f, -3.1f))));
        Item shovel = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id + "_shovel"),
                new ShovelItem(mat, new Item.Settings()
                        .attributeModifiers(ShovelItem.createAttributeModifiers(mat, 1.5f, -3.0f))));
        Item hoe = Registry.register(Registries.ITEM,
                Identifier.of(Harbor.MOD_ID, id + "_hoe"),
                new HoeItem(mat, new Item.Settings()
                        .attributeModifiers(HoeItem.createAttributeModifiers(mat, -2.0f, -1.0f))));

        // ── armure ────────────────────────────────────────────────────
        RegistryEntry<ArmorMaterial> armorMat = Registry.registerReference(
                Registries.ARMOR_MATERIAL, Identifier.of(Harbor.MOD_ID, id),
                new ArmorMaterial(
                        Map.of(ArmorItem.Type.BOOTS, prot[0],
                               ArmorItem.Type.LEGGINGS, prot[1],
                               ArmorItem.Type.CHESTPLATE, prot[2],
                               ArmorItem.Type.HELMET, prot[3]),
                        ench, SoundEvents.ITEM_ARMOR_EQUIP_DIAMOND,
                        () -> Ingredient.ofItems(gem),
                        List.of(new ArmorMaterial.Layer(Identifier.of(Harbor.MOD_ID, id))),
                        toughness, 0.0f));
        Item helmet = armorPiece(id + "_helmet", armorMat, ArmorItem.Type.HELMET, armorDurabilityMult);
        Item chestplate = armorPiece(id + "_chestplate", armorMat, ArmorItem.Type.CHESTPLATE, armorDurabilityMult);
        Item leggings = armorPiece(id + "_leggings", armorMat, ArmorItem.Type.LEGGINGS, armorDurabilityMult);
        Item boots = armorPiece(id + "_boots", armorMat, ArmorItem.Type.BOOTS, armorDurabilityMult);

        OreSet set = new OreSet(id, ore, block, raw, gem, sword, pickaxe, axe, shovel, hoe,
                helmet, chestplate, leggings, boots, armorMat);
        SETS.add(set);
        return set;
    }

    private static Item armorPiece(String id, RegistryEntry<ArmorMaterial> mat,
                                   ArmorItem.Type type, int durabilityMult) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                new ArmorItem(mat, type,
                        new Item.Settings().maxDamage(type.getMaxDamage(durabilityMult))));
    }
}
