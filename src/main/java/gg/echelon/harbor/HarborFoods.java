package gg.echelon.harbor;

import net.minecraft.component.type.FoodComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.util.Identifier;

/** La table du marin : snacks 2-4, plats 6-8, festins 10+ avec petit bonus. */
public final class HarborFoods {

    public static Item RAW_LANTERNFISH, COOKED_LANTERNFISH;
    public static Item RAW_ANGLERFISH, GRILLED_ANGLERFISH;
    public static Item RAW_SHARK_MEAT, COOKED_SHARK_MEAT;
    public static Item SHRIMP_SKEWER, DRIED_SEAWEED, CORAL_SOUP, SUSHI;
    public static Item GULL_EGG, COCONUT, FRUIT_JUICE, SAILOR_STEW, SEA_BISCUIT;
    public static Item WHOLE_COCONUT, COCONUT_MILK;

    private HarborFoods() {}

    private static Identifier id(String path) { return Identifier.of(Harbor.MOD_ID, path); }

    private static Item food(String name, FoodComponent fc) {
        return Registry.register(Registries.ITEM, id(name),
                new Item(new Item.Settings().food(fc)));
    }

    private static FoodComponent.Builder fc(int nutrition, float sat) {
        return new FoodComponent.Builder().nutrition(nutrition).saturationModifier(sat);
    }

    public static void init() {
        // ── crus (cuisson au grill / four) ────────────────────────────
        RAW_LANTERNFISH = food("raw_lanternfish", fc(1, 0.1f).build());
        RAW_ANGLERFISH = food("raw_anglerfish", fc(2, 0.1f).build());
        RAW_SHARK_MEAT = food("raw_shark_meat",
                fc(3, 0.2f).statusEffect(new StatusEffectInstance(StatusEffects.HUNGER, 200, 0), 0.4f).build());

        // ── snacks (2-4) ──────────────────────────────────────────────
        DRIED_SEAWEED = food("dried_seaweed", fc(2, 0.3f).snack().build());
        GULL_EGG = food("gull_egg", fc(2, 0.3f).build());
        SEA_BISCUIT = food("sea_biscuit", fc(3, 0.5f).build());
        COCONUT = food("coconut", fc(4, 0.5f).build());

        // ── plats (5-8) ───────────────────────────────────────────────
        COOKED_LANTERNFISH = food("cooked_lanternfish", fc(5, 0.6f).build());
        SHRIMP_SKEWER = food("shrimp_skewer", fc(6, 0.6f).build());
        // la baudroie des abysses : elle rend le souffle long
        GRILLED_ANGLERFISH = food("grilled_anglerfish",
                fc(6, 0.7f).statusEffect(new StatusEffectInstance(StatusEffects.WATER_BREATHING, 600, 0), 1f).build());
        CORAL_SOUP = food("coral_soup",
                fc(7, 0.7f).statusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 100, 0), 1f).build());
        COOKED_SHARK_MEAT = food("cooked_shark_meat",
                fc(8, 0.8f).statusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 300, 0), 1f).build());
        // sushi : nage de dauphin
        SUSHI = food("sushi",
                fc(8, 0.8f).statusEffect(new StatusEffectInstance(StatusEffects.DOLPHINS_GRACE, 400, 0), 1f).build());

        // ── festin (10+) ──────────────────────────────────────────────
        SAILOR_STEW = Registry.register(Registries.ITEM, id("sailor_stew"),
                new Item(new Item.Settings().maxCount(16).food(
                        fc(10, 1.0f)
                                .statusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 200, 0), 1f)
                                .statusEffect(new StatusEffectInstance(StatusEffects.SPEED, 400, 0), 1f)
                                .build())));

        // ── la noix de coco ───────────────────────────────────────────
        // entière : pas comestible, ça se lance ou ça s'ouvre (⇧ + clic droit)
        WHOLE_COCONUT = Registry.register(Registries.ITEM, id("whole_coconut"),
                new gg.echelon.harbor.item.WholeCoconutItem(new Item.Settings().maxCount(16)));
        // lait : peu nourrissant mais ça désaltère bien
        COCONUT_MILK = Registry.register(Registries.ITEM, id("coconut_milk"),
                new gg.echelon.harbor.item.JuiceItem(new Item.Settings().maxCount(16).food(
                        fc(2, 0.3f).alwaysEdible().build()), 7f));

        // ── jus de fruits : nourrit ET hydrate ────────────────────────
        FRUIT_JUICE = Registry.register(Registries.ITEM, id("fruit_juice"),
                new gg.echelon.harbor.item.JuiceItem(new Item.Settings().maxCount(16).food(
                        fc(4, 0.6f).alwaysEdible().build()), 6f));
    }
}
