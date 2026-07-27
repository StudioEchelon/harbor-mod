package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.Block;
import net.minecraft.component.type.AttributeModifierSlot;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * LES 4 ARMES EN ZIRCON — combat VANILLA 1.9 assumé (contrairement aux armes à
 * moveset {@link HarborWeapons} qui passent par {@link MeleeCombat}) : la vitesse
 * d'attaque et la portée sont de VRAIS attributs, le cooldown 1.9 s'applique.
 *
 * <ul>
 *   <li><b>Épée</b> — la référence : 7 ❤ de dégâts, vitesse standard (1.6/s).</li>
 *   <li><b>Épée longue</b> — tape de LOIN : +1,75 bloc d'allonge
 *       ({@code PLAYER_ENTITY_INTERACTION_RANGE}, vérifié au jar mappé 1.21.1 :
 *       c'est l'attribut lu par {@code PlayerEntity.getEntityInteractionRange()}
 *       pour la distance d'attaque — il n'existe pas de GENERIC_ATTACK_RANGE),
 *       8 dégâts, −20 % de vitesse d'attaque, −10 % de déplacement en main.</li>
 *   <li><b>Dague</b> — tape de PRÈS : −0,5 bloc d'allonge, +40 % de vitesse,
 *       4,5 dégâts, et <b>+50 % dans le dos</b> (bonus appliqué serveur via
 *       {@code AFTER_DAMAGE}, angle regard-cible → position attaquant).</li>
 *   <li><b>Katana</b> — +20 % de vitesse, 6 dégâts, et le 3ᵉ coup consécutif sur
 *       la MÊME cible en moins de 2 s frappe ×1,5 (compteur serveur/joueur).</li>
 * </ul>
 *
 * <p>Les bonus (backstab, combo katana) sont ajoutés APRÈS le coup vanilla via
 * {@link ServerLivingEntityEvents#AFTER_DAMAGE} : le coup de base garde ses
 * enchantements/crits/sweep vanilla, le bonus est un dégât additionnel avec
 * reset des i-frames (garde ré-entrant, pattern {@link MeleeCombat}).</p>
 */
public final class ZirconWeapons {

    private ZirconWeapons() {}

    // ── matériau zircon (réparation au lingot de zircon) ─────────────────
    private record ZirconMaterial(int durability, float speed, float attackDamage,
                                  int enchantability) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_IRON_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() {
            return Ingredient.ofItems(HarborBlocks.ZIRCON_INGOT);
        }
    }

    private static final ToolMaterial MAT = new ZirconMaterial(860, 6.5f, 3.0f, 20);

    /** matériau zircon partagé (860 durabilité, réparé au lingot de zircon) — pour ZirconGear. */
    public static ToolMaterial material() { return MAT; }

    /** fenêtre du combo katana (ticks) : 2 s pour enchaîner sur la même cible. */
    private static final long KATANA_WINDOW_TICKS = 40;
    /** coup qui déclenche le bonus (le 3ᵉ). */
    private static final int KATANA_HIT = 3;
    /** bonus ×1,5 = +50 % du dégât réellement subi. */
    private static final float BONUS_FRACTION = 0.5f;

    public static Item ZIRCON_SWORD, ZIRCON_LONGSWORD, ZIRCON_DAGGER, ZIRCON_KATANA;

    /** garde ré-entrant : notre dégât bonus ne re-déclenche pas AFTER_DAMAGE. */
    private static boolean reentrant = false;

    /** compteur de combo katana par ATTAQUANT (id d'entité cible + compte + tick). */
    private static final class Combo { int targetId = -1; int count; long lastTick; }
    private static final Map<UUID, Combo> KATANA_COMBO = new HashMap<>();

    public static void init() {
        // dmg = attribut de BASE (+1 de la main ajouté par Minecraft) ;
        // speed = MODIFICATEUR d'attaque (base joueur 4.0 → épée vanilla −2.4 = 1.6/s).
        ZIRCON_SWORD = register("zircon_sword", new SwordItem(MAT,
                settings(6, -2.4f, 0f, 0f)));                    // 7 dégâts, 1.6/s
        ZIRCON_LONGSWORD = register("zircon_longsword", new SwordItem(MAT,
                settings(7, -2.72f, 1.75f, -0.10f)));            // 8 dégâts, 1.28/s (−20 %), +1,75 bloc, −10 % move
        ZIRCON_DAGGER = register("zircon_dagger", new SwordItem(MAT,
                settings(3.5f, -1.76f, -0.5f, 0f)));             // 4,5 dégâts, 2.24/s (+40 %), −0,5 bloc
        ZIRCON_KATANA = register("zircon_katana", new SwordItem(MAT,
                settings(5, -2.08f, 0f, 0f)));                   // 6 dégâts, 1.92/s (+20 %)

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(ZIRCON_SWORD);
            entries.add(ZIRCON_LONGSWORD);
            entries.add(ZIRCON_DAGGER);
            entries.add(ZIRCON_KATANA);
        });

        // ── thème élémentaire (additif, indépendant du système de modes Zircon.java) ──
        ZirconElement.registerThemed(ZIRCON_SWORD);
        ZirconElement.registerThemed(ZIRCON_LONGSWORD);
        ZirconElement.registerThemed(ZIRCON_DAGGER);
        ZirconElement.registerThemed(ZIRCON_KATANA);

        // ── bonus serveur APRÈS le coup vanilla (backstab dague, combo katana) ──
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            // coup de mêlée DIRECT d'un joueur uniquement (pas de flèche/TNT)
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker)
                    || source.getSource() != attacker) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;
            ItemStack heldStack = attacker.getMainHandStack();
            Item held = heldStack.getItem();

            // ── thème élémentaire additif : feu (ignite 3 s) / glace (Lenteur I, 3 s) ──
            if (held == ZIRCON_SWORD || held == ZIRCON_LONGSWORD
                    || held == ZIRCON_DAGGER || held == ZIRCON_KATANA) {
                switch (ZirconElement.get(heldStack)) {
                    case FIRE -> entity.setOnFireFor(3);
                    case ICE -> entity.addStatusEffect(
                            new StatusEffectInstance(StatusEffects.SLOWNESS, 60, 0));
                    case MAGIC -> { /* pas d'effet au corps-à-corps : réservé au bâton */ }
                }
            }

            if (held == ZIRCON_DAGGER && isBehind(attacker, entity)) {
                dealBonus(world, attacker, entity, taken * BONUS_FRACTION);
                world.spawnParticles(ParticleTypes.CRIT,
                        entity.getX(), entity.getBodyY(0.6), entity.getZ(),
                        12, 0.3, 0.3, 0.3, 0.25);
                world.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                        SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.PLAYERS, 0.9f, 1.35f);
            } else if (held == ZIRCON_KATANA) {
                long tick = world.getTime();
                Combo c = KATANA_COMBO.computeIfAbsent(attacker.getUuid(), k -> new Combo());
                boolean chained = c.targetId == entity.getId()
                        && tick - c.lastTick <= KATANA_WINDOW_TICKS;
                c.count = chained ? c.count + 1 : 1;
                c.targetId = entity.getId();
                c.lastTick = tick;
                if (c.count >= KATANA_HIT) {
                    c.count = 0;   // le combo repart de zéro après le coup fort
                    dealBonus(world, attacker, entity, taken * BONUS_FRACTION);
                    world.spawnParticles(ParticleTypes.SWEEP_ATTACK,
                            entity.getX(), entity.getBodyY(0.5), entity.getZ(), 1, 0, 0, 0, 0);
                    world.spawnParticles(ParticleTypes.ENCHANTED_HIT,
                            entity.getX(), entity.getBodyY(0.6), entity.getZ(),
                            10, 0.3, 0.3, 0.3, 0.2);
                    world.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                            SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, 1.0f, 1.5f);
                }
            }
        });

        // FUITE : compteur de combo transient — purgé au départ du joueur.
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> KATANA_COMBO.remove(handler.player.getUuid()));
    }

    /** dégât bonus avec reset des i-frames (sinon il serait absorbé) + garde. */
    private static void dealBonus(ServerWorld world, ServerPlayerEntity attacker,
                                  LivingEntity victim, float amount) {
        if (amount <= 0f || !victim.isAlive()) return;
        reentrant = true;
        try {
            victim.timeUntilRegen = 0;
            victim.damage(world.getDamageSources().playerAttack(attacker), amount);
        } finally {
            reentrant = false;
        }
    }

    /** la cible tourne-t-elle le dos à l'attaquant ? (même géométrie que MeleeCombat) */
    private static boolean isBehind(ServerPlayerEntity attacker, LivingEntity victim) {
        Vec3d look = Vec3d.fromPolar(0, victim.getYaw()).normalize();
        Vec3d toAtk = attacker.getPos().subtract(victim.getPos());
        toAtk = new Vec3d(toAtk.x, 0, toAtk.z);
        if (toAtk.lengthSquared() < 1e-4) return false;
        return look.dotProduct(toAtk.normalize()) < -0.2;
    }

    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }

    /**
     * dégâts + vitesse d'attaque (pattern {@link SwordItem#createAttributeModifiers})
     * + allonge (±, {@code PLAYER_ENTITY_INTERACTION_RANGE}) + malus de déplacement
     * en main ({@code ADD_MULTIPLIED_TOTAL}, −10 % = −0.10).
     */
    private static Item.Settings settings(float damage, float speed, float reach, float moveMul) {
        var builder = AttributeModifiersComponent.builder()
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        new EntityAttributeModifier(Item.BASE_ATTACK_DAMAGE_MODIFIER_ID,
                                damage, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        new EntityAttributeModifier(Item.BASE_ATTACK_SPEED_MODIFIER_ID,
                                speed, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND);
        if (reach != 0f) {
            builder.add(EntityAttributes.PLAYER_ENTITY_INTERACTION_RANGE,
                    new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "zircon_reach"),
                            reach, EntityAttributeModifier.Operation.ADD_VALUE),
                    AttributeModifierSlot.MAINHAND);
        }
        if (moveMul != 0f) {
            builder.add(EntityAttributes.GENERIC_MOVEMENT_SPEED,
                    new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "zircon_weight"),
                            moveMul, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
                    AttributeModifierSlot.MAINHAND);
        }
        return new Item.Settings().attributeModifiers(builder.build());
    }
}
