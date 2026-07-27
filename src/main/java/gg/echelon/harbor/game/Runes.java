package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifierSlot;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.MiningToolItem;
import net.minecraft.item.RangedWeaponItem;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolItem;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * TABLE DE RUNES — modificateurs SITUATIONNELS cumulables appliqués À un
 * équipement précis (arme/outil/armure), complémentaires à l'enclume émeraude
 * (stats brutes) et au labo (arbre de tech global). 2-3 runes max par item,
 * stockées en NBT ({@code CUSTOM_DATA} → liste "HarborRunes", pattern
 * {@link gg.echelon.harbor.item.BackpackItem}).
 *
 * <p>Runes à effet ATTRIBUT (dégâts, vitesse d'attaque, allonge, minage,
 * nage, armure, anti-KB, chance/luck) : recalculées en un seul
 * {@link AttributeModifiersComponent} posé sur le STACK (composants base de
 * l'item + somme des runes) à chaque ajout/retrait — {@link #recompute}.</p>
 *
 * <p>Runes à effet ÉVÉNEMENTIEL (crit, vol de vie, étourdissement, résistance
 * dégâts, double drop, respiration/feu/poison/regen, XP métier, loot rare) :
 * lues depuis le NBT au moment du trigger, pattern garde ré-entrante identique
 * à {@link ZirconWeapons}.</p>
 */
public final class Runes {

    private Runes() {}

    public static final int MAX_SLOTS = 3;
    private static final String NBT_KEY = "HarborRunes";
    private static final Random RNG = new Random();

    public enum Cat { COMBAT, UTILITY, DEFENSE, RARE }
    public enum Rarity { COMMUN, PEU_COMMUN, RARE }

    public enum RuneEffect {
        // ── COMBAT (7) ────────────────────────────────────────────────
        DAMAGE("damage", "Rune de Puissance", Cat.COMBAT, Rarity.COMMUN, 0.08f, 150),
        ATTACK_SPEED("attack_speed", "Rune de Célérité", Cat.COMBAT, Rarity.COMMUN, 0.10f, 150),
        CRIT_CHANCE("crit_chance", "Rune Tranchante", Cat.COMBAT, Rarity.PEU_COMMUN, 0.15f, 260),
        REACH("reach", "Rune d'Allonge", Cat.COMBAT, Rarity.PEU_COMMUN, 0.5f, 220),
        LIFESTEAL("lifesteal", "Rune Vampirique", Cat.COMBAT, Rarity.RARE, 0.10f, 420),
        DAMAGE_RESIST("damage_resist", "Rune de Fermeté", Cat.COMBAT, Rarity.PEU_COMMUN, 0.08f, 260),
        STUN_CHANCE("stun_chance", "Rune Sismique", Cat.COMBAT, Rarity.RARE, 0.12f, 420),

        // ── UTILITAIRE (7) ───────────────────────────────────────────
        MINING_SPEED("mining_speed", "Rune du Mineur", Cat.UTILITY, Rarity.COMMUN, 0.20f, 150),
        DOUBLE_DROP("double_drop", "Rune d'Abondance", Cat.UTILITY, Rarity.RARE, 0.10f, 420),
        DURABILITY("durability", "Rune de Robustesse", Cat.UTILITY, Rarity.COMMUN, 0.50f, 180),
        SWIM_SPEED("swim_speed", "Rune Nageuse", Cat.UTILITY, Rarity.PEU_COMMUN, 0.15f, 220),
        WATER_BREATH("water_breath", "Rune Abyssale", Cat.UTILITY, Rarity.PEU_COMMUN, 1f, 260),
        FISHING_LUCK("fishing_luck", "Rune du Pêcheur", Cat.UTILITY, Rarity.PEU_COMMUN, 1f, 220),
        JOB_XP("job_xp", "Rune du Métier", Cat.UTILITY, Rarity.PEU_COMMUN, 0.10f, 260),

        // ── DÉFENSE (5) ──────────────────────────────────────────────
        ARMOR("armor", "Rune de Blindage", Cat.DEFENSE, Rarity.COMMUN, 2f, 150),
        FIRE_RESIST("fire_resist", "Rune Ignifuge", Cat.DEFENSE, Rarity.PEU_COMMUN, 1f, 220),
        POISON_RESIST("poison_resist", "Rune Antidote", Cat.DEFENSE, Rarity.PEU_COMMUN, 1f, 220),
        KNOCKBACK_REDUC("knockback_reduc", "Rune d'Ancrage", Cat.DEFENSE, Rarity.COMMUN, 0.20f, 150),
        REGEN("regen", "Rune de Régénération", Cat.DEFENSE, Rarity.PEU_COMMUN, 1f, 260),

        // ── RARE / SPÉCIAL (1) ───────────────────────────────────────
        RARE_LOOT("rare_loot", "Rune de Fortune", Cat.RARE, Rarity.RARE, 1f, 500);

        public final String id, label;
        public final Cat cat;
        public final Rarity rarity;
        public final float mag;
        public final int applyCost;

        RuneEffect(String id, String label, Cat cat, Rarity rarity, float mag, int applyCost) {
            this.id = id; this.label = label; this.cat = cat; this.rarity = rarity;
            this.mag = mag; this.applyCost = applyCost;
        }

        public static RuneEffect byId(String id) {
            for (RuneEffect e : values()) if (e.id.equals(id)) return e;
            return null;
        }
    }

    /** coût fixe de retrait — la rune détruite (économie de l'Or) ; documenté PROGRESS.md. */
    public static final int REMOVE_COST = 80;

    // ── stockage NBT ─────────────────────────────────────────────────
    public static List<RuneEffect> getRunes(ItemStack stack) {
        List<RuneEffect> out = new ArrayList<>();
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (nc == null) return out;
        NbtCompound nbt = nc.copyNbt();
        if (!nbt.contains(NBT_KEY)) return out;
        NbtList list = nbt.getList(NBT_KEY, net.minecraft.nbt.NbtElement.STRING_TYPE);
        for (int i = 0; i < list.size(); i++) {
            RuneEffect e = RuneEffect.byId(list.getString(i));
            if (e != null) out.add(e);
        }
        return out;
    }

    public static boolean canAdd(ItemStack stack, RuneEffect eff) {
        List<RuneEffect> cur = getRunes(stack);
        return cur.size() < MAX_SLOTS && !cur.contains(eff);
    }

    /** applique une rune (déjà validée) et recalcule les attributs. */
    public static void add(ItemStack stack, RuneEffect eff) {
        NbtComponent nc = stack.getOrDefault(DataComponentTypes.CUSTOM_DATA, NbtComponent.DEFAULT);
        NbtCompound nbt = nc.copyNbt();
        NbtList list = nbt.getList(NBT_KEY, net.minecraft.nbt.NbtElement.STRING_TYPE);
        list.add(NbtString.of(eff.id));
        nbt.put(NBT_KEY, list);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        recompute(stack);
    }

    /** retire la DERNIÈRE rune appliquée (LIFO) — détruite, pas récupérée (choix : simplicité + sink d'Or). */
    public static RuneEffect removeLast(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (nc == null) return null;
        NbtCompound nbt = nc.copyNbt();
        if (!nbt.contains(NBT_KEY)) return null;
        NbtList list = nbt.getList(NBT_KEY, net.minecraft.nbt.NbtElement.STRING_TYPE);
        if (list.isEmpty()) return null;
        String removed = list.getString(list.size() - 1);
        list.remove(list.size() - 1);
        nbt.put(NBT_KEY, list);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        recompute(stack);
        return RuneEffect.byId(removed);
    }

    /** recalcule ATTRIBUTE_MODIFIERS (base item + somme des runes attribut) et MAX_DAMAGE (durabilité). */
    public static void recompute(ItemStack stack) {
        List<RuneEffect> runes = getRunes(stack);
        ItemStack baseline = new ItemStack(stack.getItem());   // composants d'origine, non modifiés
        AttributeModifiersComponent base = baseline.getOrDefault(DataComponentTypes.ATTRIBUTE_MODIFIERS,
                AttributeModifiersComponent.DEFAULT);
        var builder = AttributeModifiersComponent.builder();
        base.modifiers().forEach(e -> builder.add(e.attribute(), e.modifier(), e.slot()));

        for (RuneEffect r : runes) {
            switch (r) {
                case DAMAGE -> builder.add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), AttributeModifierSlot.ANY);
                case ATTACK_SPEED -> builder.add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), AttributeModifierSlot.ANY);
                case REACH -> builder.add(EntityAttributes.PLAYER_ENTITY_INTERACTION_RANGE,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.ANY);
                case MINING_SPEED -> builder.add(EntityAttributes.PLAYER_BLOCK_BREAK_SPEED,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), AttributeModifierSlot.ANY);
                case SWIM_SPEED -> builder.add(EntityAttributes.GENERIC_MOVEMENT_SPEED,
                        mod(r, r.mag * 0.1f, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL), AttributeModifierSlot.ANY);
                case ARMOR -> builder.add(EntityAttributes.GENERIC_ARMOR,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.ANY);
                case KNOCKBACK_REDUC -> builder.add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.ANY);
                case FISHING_LUCK, RARE_LOOT -> builder.add(EntityAttributes.GENERIC_LUCK,
                        mod(r, r.mag, EntityAttributeModifier.Operation.ADD_VALUE), AttributeModifierSlot.ANY);
                default -> { /* événementiel, pas d'attribut */ }
            }
        }
        stack.set(DataComponentTypes.ATTRIBUTE_MODIFIERS, builder.build());

        // durabilité : recalculée depuis le max D'ORIGINE (pas cumulatif sur un max déjà gonflé)
        Integer baseMax = baseline.get(DataComponentTypes.MAX_DAMAGE);
        if (baseMax != null && baseMax > 0) {
            float bonus = 0f;
            for (RuneEffect r : runes) if (r == RuneEffect.DURABILITY) bonus += r.mag;
            int newMax = Math.round(baseMax * (1f + bonus));
            if (newMax != baseMax) stack.set(DataComponentTypes.MAX_DAMAGE, newMax);
        }

        // tooltip : la LORE vanilla s'affiche automatiquement sur n'importe quel
        // écran (y compris le kit HarborTooltip, en lecture seule) — pas besoin
        // d'event dédié.
        if (runes.isEmpty()) {
            stack.remove(DataComponentTypes.LORE);
        } else {
            List<Text> lore = new ArrayList<>();
            lore.add(Text.literal("§d✦ Runes (" + runes.size() + "/" + MAX_SLOTS + ")"));
            for (RuneEffect r : runes) {
                lore.add(Text.literal("§7 • §f" + r.label + " §8— §7" + describeEffect(r)));
            }
            stack.set(DataComponentTypes.LORE, new LoreComponent(lore));
        }
    }

    private static EntityAttributeModifier mod(RuneEffect r, float value, EntityAttributeModifier.Operation op) {
        return new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "rune_" + r.id), value, op);
    }

    // ── applicabilité (arme / outil / armure) ───────────────────────
    public static boolean isRuneable(ItemStack stack) {
        var it = stack.getItem();
        return it instanceof SwordItem || it instanceof MiningToolItem || it instanceof ToolItem
                || it instanceof ArmorItem || it instanceof RangedWeaponItem;
    }

    private static float sumRune(ItemStack stack, RuneEffect wanted) {
        float total = 0f;
        for (RuneEffect r : getRunes(stack)) if (r == wanted) total += r.mag;
        return total;
    }

    /** hook exposé pour la boutique (Shop.java, non modifié ici) : bonus % Or gagné — non câblé faute de RARE_LOOT dédiée, réservé si besoin futur. */
    public static float jobXpMultiplier(ItemStack stack) { return sumRune(stack, RuneEffect.JOB_XP); }

    // ── garde ré-entrante (mêmes précautions que ZirconWeapons) ──────
    private static boolean reentrant = false;

    public static void init() {
        // ── COMBAT événementiel : crit, vol de vie, étourdissement, résistance ──
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;

            // côté ATTAQUANT : crit / vol de vie / étourdissement
            if (source.getAttacker() instanceof ServerPlayerEntity attacker && source.getSource() == attacker) {
                ItemStack held = attacker.getMainHandStack();
                List<RuneEffect> runes = getRunes(held);

                float lifesteal = 0f, critChance = 0f, stunChance = 0f;
                for (RuneEffect r : runes) {
                    if (r == RuneEffect.LIFESTEAL) lifesteal += r.mag;
                    if (r == RuneEffect.CRIT_CHANCE) critChance += r.mag;
                    if (r == RuneEffect.STUN_CHANCE) stunChance += r.mag;
                }
                if (critChance > 0f && RNG.nextFloat() < critChance) {
                    dealBonus(world, attacker, entity, taken * 0.5f);
                }
                if (lifesteal > 0f) {
                    attacker.heal(taken * lifesteal);
                }
                if (stunChance > 0f && RNG.nextFloat() < stunChance && entity instanceof LivingEntity le) {
                    le.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 40, 3));
                    le.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, 40, 2));
                }
            }

            // côté VICTIME : résistance aux dégâts (heal-back partiel, post-hoc)
            if (entity instanceof ServerPlayerEntity victim) {
                float resist = 0f;
                for (int i = 0; i < victim.getInventory().size(); i++) {
                    resist += sumRune(victim.getInventory().getStack(i), RuneEffect.DAMAGE_RESIST);
                }
                if (resist > 0f) {
                    reentrant = true;
                    try { victim.heal(Math.min(taken, taken * Math.min(resist, 0.6f))); }
                    finally { reentrant = false; }
                }
            }
        });

        // ── UTILITAIRE : double drop minage ──────────────────────────
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (world.isClient || !(player instanceof ServerPlayerEntity sp)) return;
            float chance = sumRune(sp.getMainHandStack(), RuneEffect.DOUBLE_DROP);
            if (chance > 0f && RNG.nextFloat() < chance) {
                var drops = state.getBlock().getDefaultState().getBlock()
                        .asItem();
                if (drops != net.minecraft.item.Items.AIR) {
                    net.minecraft.entity.ItemEntity ie = new net.minecraft.entity.ItemEntity(world,
                            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(drops));
                    world.spawnEntity(ie);
                }
            }
        });

        // ── DÉFENSE / UTILITAIRE passifs : respiration, feu, poison, regen (tick) ──
        ServerTickEvents.END_WORLD_TICK.register(world -> {
            if (world.getTime() % 20 != 0) return; // 1×/s
            for (ServerPlayerEntity p : world.getPlayers()) {
                float waterBreath = 0f, fireRes = 0f, poisonRes = 0f, regen = 0f;
                for (int i = 0; i < p.getInventory().size(); i++) {
                    ItemStack s = p.getInventory().getStack(i);
                    for (RuneEffect r : getRunes(s)) {
                        if (r == RuneEffect.WATER_BREATH) waterBreath = Math.max(waterBreath, r.mag);
                        if (r == RuneEffect.FIRE_RESIST) fireRes = Math.max(fireRes, r.mag);
                        if (r == RuneEffect.POISON_RESIST) poisonRes = Math.max(poisonRes, r.mag);
                        if (r == RuneEffect.REGEN) regen = Math.max(regen, r.mag);
                    }
                }
                if (waterBreath > 0f) p.addStatusEffect(new StatusEffectInstance(StatusEffects.WATER_BREATHING, 40, 0, true, false));
                if (fireRes > 0f) p.addStatusEffect(new StatusEffectInstance(StatusEffects.FIRE_RESISTANCE, 40, 0, true, false));
                if (poisonRes > 0f && p.hasStatusEffect(StatusEffects.POISON)) p.removeStatusEffect(StatusEffects.POISON);
                if (regen > 0f) p.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 40, 0, true, false));
            }
        });

        // ── obtention : loot dans les coffres de donjon vanilla (pas de recette
        // craft dédiée faute de temps — documenté PROGRESS.md/rapport) ──
        net.fabricmc.fabric.api.loot.v3.LootTableEvents.MODIFY.register((key, tableBuilder, source, wrapperLookup) -> {
            String path = key.getValue().getPath();
            if (!source.isBuiltin()) return;
            if (!(path.equals("chests/simple_dungeon") || path.equals("chests/stronghold_corridor")
                    || path.equals("chests/abandoned_mineshaft") || path.equals("chests/buried_treasure"))) return;
            RuneEffect[] all = RuneEffect.values();
            RuneEffect pick = all[RNG.nextInt(all.length)];
            Item ruleItem = gg.echelon.harbor.HarborRunes.RUNE_ITEMS.get(pick);
            if (ruleItem == null) return;
            tableBuilder.pool(net.minecraft.loot.LootPool.builder()
                    .rolls(net.minecraft.loot.provider.number.ConstantLootNumberProvider.create(1))
                    .with(net.minecraft.loot.entry.ItemEntry.builder(ruleItem))
                    .conditionally(net.minecraft.loot.condition.RandomChanceLootCondition.builder(0.12f)));
        });

        // tooltip des runes appliquées sur l'équipement : composant LORE vanilla,
        // posé/retiré dans recompute() — s'affiche partout sans event dédié.
    }

    private static void dealBonus(ServerWorld world, ServerPlayerEntity attacker, LivingEntity victim, float amount) {
        if (amount <= 0f || !victim.isAlive()) return;
        reentrant = true;
        try {
            victim.timeUntilRegen = 0;
            victim.damage(world.getDamageSources().playerAttack(attacker), amount);
        } finally { reentrant = false; }
    }

    /** description chiffrée courte pour le tooltip. */
    public static String describeEffect(RuneEffect r) {
        return switch (r) {
            case DAMAGE -> "+" + pct(r.mag) + " dégâts";
            case ATTACK_SPEED -> "+" + pct(r.mag) + " vitesse d'attaque";
            case CRIT_CHANCE -> pct(r.mag) + " chance crit (×1.5)";
            case REACH -> "+" + r.mag + " bloc d'allonge";
            case LIFESTEAL -> pct(r.mag) + " vol de vie";
            case DAMAGE_RESIST -> "-" + pct(r.mag) + " dégâts subis";
            case STUN_CHANCE -> pct(r.mag) + " chance d'étourdir";
            case MINING_SPEED -> "+" + pct(r.mag) + " vitesse de minage";
            case DOUBLE_DROP -> pct(r.mag) + " double drop";
            case DURABILITY -> "+" + pct(r.mag) + " durabilité";
            case SWIM_SPEED -> "+" + pct(r.mag) + " vitesse de nage";
            case WATER_BREATH -> "respiration aquatique";
            case FISHING_LUCK -> "+chance de pêche (luck)";
            case JOB_XP -> "+" + pct(r.mag) + " XP métier (approx.)";
            case ARMOR -> "+" + (int) r.mag + " armure";
            case FIRE_RESIST -> "résistance au feu";
            case POISON_RESIST -> "résistance au poison";
            case KNOCKBACK_REDUC -> "-" + pct(r.mag) + " recul subi";
            case REGEN -> "régénération lente";
            case RARE_LOOT -> "+chance de loot rare (luck)";
        };
    }

    private static String pct(float f) { return Math.round(f * 100) + "%"; }
}
