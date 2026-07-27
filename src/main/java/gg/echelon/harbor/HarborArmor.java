package gg.echelon.harbor;

import gg.echelon.harbor.game.Perf;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ArmorMaterial;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SYSTÈME D'ARMURES : 10 sets de progression + la combinaison de plongée.
 * Chaque set = 4 pièces + un bonus quand le set est complet (tick 1×/s).
 * La wetsuit protège en plus de la pression des profondeurs (cf. {@link gg.echelon.harbor.game.Pressure}).
 */
public final class HarborArmor {

    // ── matériaux d'artisanat ─────────────────────────────────────────
    public static Item SAILCLOTH;            // étoffe de voile (départ)
    public static Item SHARK_LEATHER;        // drop des requins
    public static Item LANTERN_SCALE;        // drop des poissons-lanternes
    public static Item CORAL_SHARD;          // taillé dans le corail
    public static Item ABYSS_BONE;           // os + sac d'encre
    public static Item SUNKEN_BRONZE;        // cuivre refondu façon épave
    public static Item KRAKEN_PLATE;         // drop du Kraken

    // ── pièces (indices : 0 casque, 1 plastron, 2 jambières, 3 bottes) ─
    public static Item[] SAILCLOTH_SET, SHARKSKIN_SET, LANTERNSCALE_SET, CORAL_SET,
            TURTLESHELL_SET, ABYSSBONE_SET, BRONZE_SET, KRAKENPLATE_SET, CAPTAIN_SET, WETSUIT_SET;

    /** pièce -> id du set (sert au check "set complet"). */
    private static final Map<Item, String> PIECE_SET = new HashMap<>();

    private HarborArmor() {}

    public static void init() {
        // matériaux
        SAILCLOTH     = mat("sailcloth");
        SHARK_LEATHER = mat("shark_leather");
        LANTERN_SCALE = mat("lantern_scale");
        CORAL_SHARD   = mat("coral_shard");
        ABYSS_BONE    = mat("abyss_bone");
        SUNKEN_BRONZE = mat("sunken_bronze");
        KRAKEN_PLATE  = mat("kraken_plate");

        // sets : id, protections B/L/C/H, enchantabilité, son, ténacité, kb, durabilité (mult), couleur, ingrédient
        SAILCLOTH_SET    = set("sailcloth",    1, 2, 3, 1, 12, SoundEvents.ITEM_ARMOR_EQUIP_LEATHER,   0f,   0f,    6, 0xE8DFC8, () -> SAILCLOTH);
        SHARKSKIN_SET    = set("sharkskin",    2, 3, 4, 2, 14, SoundEvents.ITEM_ARMOR_EQUIP_LEATHER,   0f,   0f,   12, 0x5E7385, () -> SHARK_LEATHER);
        LANTERNSCALE_SET = set("lanternscale", 2, 4, 5, 2, 20, SoundEvents.ITEM_ARMOR_EQUIP_CHAIN,     0f,   0f,   15, 0x35C8B4, () -> LANTERN_SCALE);
        CORAL_SET        = set("coral",        2, 4, 5, 2, 14, SoundEvents.ITEM_ARMOR_EQUIP_TURTLE,    0f,   0f,   14, 0xE86A7A, () -> CORAL_SHARD);
        TURTLESHELL_SET  = set("turtleshell",  2, 5, 6, 3, 12, SoundEvents.ITEM_ARMOR_EQUIP_TURTLE,    1f,   0f,   18, 0x6E9E48, () -> net.minecraft.item.Items.TURTLE_SCUTE);
        ABYSSBONE_SET    = set("abyssbone",    3, 5, 6, 3, 16, SoundEvents.ITEM_ARMOR_EQUIP_CHAIN,     1f,   0f,   20, 0xCFC9B8, () -> ABYSS_BONE);
        BRONZE_SET       = set("bronze",       3, 6, 7, 3, 14, SoundEvents.ITEM_ARMOR_EQUIP_IRON,      1.5f, 0f,   22, 0xB07038, () -> SUNKEN_BRONZE);
        KRAKENPLATE_SET  = set("krakenplate",  3, 6, 8, 3, 18, SoundEvents.ITEM_ARMOR_EQUIP_NETHERITE, 2.5f, 0.05f, 30, 0x5A3A78, () -> KRAKEN_PLATE);
        CAPTAIN_SET      = set("captain",      4, 7, 9, 4, 22, SoundEvents.ITEM_ARMOR_EQUIP_NETHERITE, 3f,   0.1f,  34, 0x1E3A5F, () -> HarborBlocks.GOLDEN_TREASURE);
        WETSUIT_SET      = set("wetsuit",      1, 2, 3, 1, 16, SoundEvents.ITEM_ARMOR_EQUIP_LEATHER,   0f,   0f,   16, 0x22262B, () -> SHARK_LEATHER);

        // le set zircon existe déjà côté HarborBlocks : on le raccorde au système de bonus
        for (Item it : new Item[]{HarborBlocks.ZIRCON_HELMET, HarborBlocks.ZIRCON_CHESTPLATE,
                HarborBlocks.ZIRCON_LEGGINGS, HarborBlocks.ZIRCON_BOOTS}) {
            PIECE_SET.put(it, "zircon");
        }

        // onglet créatif Harbor
        RegistryKey<ItemGroup> group = RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"));
        ItemGroupEvents.modifyEntriesEvent(group).register(entries -> {
            for (Item m : new Item[]{SAILCLOTH, SHARK_LEATHER, LANTERN_SCALE, CORAL_SHARD,
                    ABYSS_BONE, SUNKEN_BRONZE, KRAKEN_PLATE}) entries.add(m);
            for (Item[] s : new Item[][]{SAILCLOTH_SET, SHARKSKIN_SET, LANTERNSCALE_SET, CORAL_SET,
                    TURTLESHELL_SET, ABYSSBONE_SET, BRONZE_SET, KRAKENPLATE_SET, CAPTAIN_SET, WETSUIT_SET}) {
                for (Item p : s) entries.add(p);
            }
        });

        // ── bonus de set : check 1×/s côté serveur ────────────────────
        Perf.tick("armure", srv -> {
            if (srv.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                String set = fullSet(pl);
                if (set != null) applyBonus(pl, set);
            }
        });
    }

    /** id du set si les 4 pièces équipées appartiennent au même set, sinon null. */
    public static String fullSet(net.minecraft.entity.player.PlayerEntity pl) {
        String set = PIECE_SET.get(pl.getEquippedStack(EquipmentSlot.HEAD).getItem());
        if (set == null) return null;
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            if (!set.equals(PIECE_SET.get(pl.getEquippedStack(s).getItem()))) return null;
        }
        return set;
    }

    /** id du set auquel appartient une pièce, ou null (lecture tooltip). */
    public static String setOf(Item item) {
        return PIECE_SET.get(item);
    }

    /** la combinaison de plongée complète ? (utilisé par la pression) */
    public static boolean hasFullWetsuit(net.minecraft.entity.player.PlayerEntity pl) {
        return "wetsuit".equals(fullSet(pl));
    }

    private static void applyBonus(ServerPlayerEntity pl, String set) {
        boolean inWater = pl.isSubmergedInWater();
        switch (set) {
            case "sailcloth" -> fx(pl, StatusEffects.SPEED, 0);                     // léger comme une voile
            case "sharkskin" -> { if (inWater) fx(pl, StatusEffects.DOLPHINS_GRACE, 0); }
            case "lanternscale" -> { if (inWater) fx(pl, StatusEffects.NIGHT_VISION, 0); }
            case "coral" -> { if (pl.isTouchingWater()) fx(pl, StatusEffects.REGENERATION, 0); }
            case "turtleshell" -> { if (inWater) fx(pl, StatusEffects.WATER_BREATHING, 0); } // apnée prolongée
            case "abyssbone" -> { if (inWater) fx(pl, StatusEffects.STRENGTH, 0); }
            case "bronze" -> fx(pl, StatusEffects.FIRE_RESISTANCE, 0);              // canons & barils
            case "zircon" -> fx(pl, StatusEffects.RESISTANCE, 0);
            case "krakenplate" -> {
                if (!pl.hasStatusEffect(StatusEffects.ABSORPTION)) {
                    pl.addStatusEffect(new StatusEffectInstance(StatusEffects.ABSORPTION, 600, 1, true, false));
                }
            }
            case "captain" -> { fx(pl, StatusEffects.SPEED, 0); fx(pl, StatusEffects.LUCK, 0); }
            case "wetsuit" -> { if (inWater) fx(pl, StatusEffects.DOLPHINS_GRACE, 0); } // + anti-pression
        }
    }

    /** effet discret renouvelé en continu (pas de particules). */
    private static void fx(ServerPlayerEntity pl, RegistryEntry<net.minecraft.entity.effect.StatusEffect> effect, int amp) {
        pl.addStatusEffect(new StatusEffectInstance(effect, 60, amp, true, false));
    }

    // ── helpers d'enregistrement ──────────────────────────────────────

    private static Item mat(String id) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id),
                new Item(new Item.Settings()));
    }

    private static Item[] set(String id, int boots, int legs, int chest, int helm, int ench,
                              RegistryEntry<SoundEvent> sound, float toughness, float kb, int durability,
                              int color, java.util.function.Supplier<Item> repair) {
        RegistryEntry<ArmorMaterial> material = Registry.registerReference(Registries.ARMOR_MATERIAL,
                Identifier.of(Harbor.MOD_ID, id),
                new ArmorMaterial(
                        Map.of(ArmorItem.Type.BOOTS, boots,
                                ArmorItem.Type.LEGGINGS, legs,
                                ArmorItem.Type.CHESTPLATE, chest,
                                ArmorItem.Type.HELMET, helm),
                        ench, sound,
                        () -> Ingredient.ofItems(repair.get()),
                        // calque cuir teinté = rendu de secours ; le vrai style vient de l'ArmorRenderer client
                        List.of(new ArmorMaterial.Layer(Identifier.ofVanilla("leather"), "", true)),
                        toughness, kb));

        Item[] pieces = new Item[4];
        ArmorItem.Type[] types = {ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE,
                ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS};
        String[] suffixes = {"helmet", "chestplate", "leggings", "boots"};
        for (int i = 0; i < 4; i++) {
            pieces[i] = Registry.register(Registries.ITEM,
                    Identifier.of(Harbor.MOD_ID, id + "_" + suffixes[i]),
                    new ArmorItem(material, types[i], new Item.Settings()
                            .maxDamage(types[i].getMaxDamage(durability))
                            .component(DataComponentTypes.DYED_COLOR, new DyedColorComponent(color, false))));
            PIECE_SET.put(pieces[i], id);
        }
        return pieces;
    }
}
