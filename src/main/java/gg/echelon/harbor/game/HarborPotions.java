package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.potion.Potion;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;

/**
 * LES POTIONS HARBOR — brassables UNIQUEMENT dans l'alambic en sphène
 * ({@link gg.echelon.harbor.block.AlembicBlockEntity}), jamais au chaudron
 * vanilla (aucune recette n'est publiée dans le registre de brassage
 * vanilla). Deux familles :
 * <ul>
 *   <li>paliers RENFORCÉS de potions vanilla (durée/amplitude au-delà du
 *       maximum atteignable normalement) ;</li>
 *   <li>4 effets entièrement nouveaux — voir {@link HarborStatusEffects}.</li>
 * </ul>
 * Réutilisent l'item vanilla {@code minecraft:potion} : seul le composant
 * POTION_CONTENTS change (pas de nouvel item = pas de nouvelle texture à
 * produire).
 */
public final class HarborPotions {

    /** Force du Kraken — Force III, 3 min (vanilla max : Force II, 1:30). */
    public static RegistryEntry<Potion> STRENGTH_KRAKEN;
    /** Vitesse Abyssale — Vitesse II, 6 min (vanilla max courant : Vitesse II, 1:30). */
    public static RegistryEntry<Potion> SWIFTNESS_ABYSSAL;
    /** Régénération Corail — Régén III, 1 min (vanilla max : Régén II, 0:45). */
    public static RegistryEntry<Potion> REGENERATION_CORAIL;

    /** Pieds Marins — 5 min. */
    public static RegistryEntry<Potion> SEA_LEGS;
    /** Œil de la Profondeur — 5 min. */
    public static RegistryEntry<Potion> DEEP_EYE;
    /** Sang de Requin — 1 min. */
    public static RegistryEntry<Potion> SHARK_BLOOD;
    /** Calme Plat — 10 min. */
    public static RegistryEntry<Potion> DEAD_CALM;

    private HarborPotions() {}

    public static void init() {
        STRENGTH_KRAKEN = register("strength_kraken",
                new StatusEffectInstance(StatusEffects.STRENGTH, 3600, 2));
        SWIFTNESS_ABYSSAL = register("swiftness_abyssal",
                new StatusEffectInstance(StatusEffects.SPEED, 7200, 1));
        REGENERATION_CORAIL = register("regeneration_corail",
                new StatusEffectInstance(StatusEffects.REGENERATION, 1200, 2));

        SEA_LEGS = register("sea_legs_potion",
                new StatusEffectInstance(HarborStatusEffects.SEA_LEGS, 6000, 0));
        DEEP_EYE = register("deep_eye_potion",
                new StatusEffectInstance(HarborStatusEffects.DEEP_EYE, 6000, 0));
        SHARK_BLOOD = register("shark_blood_potion",
                new StatusEffectInstance(HarborStatusEffects.SHARK_BLOOD, 1200, 0));
        DEAD_CALM = register("dead_calm_potion",
                new StatusEffectInstance(HarborStatusEffects.DEAD_CALM, 12000, 0));
    }

    private static RegistryEntry<Potion> register(String id, StatusEffectInstance effect) {
        return Registry.registerReference(Registries.POTION,
                Identifier.of(Harbor.MOD_ID, id), new Potion(id, effect));
    }
}
