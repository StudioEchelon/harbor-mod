package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.Block;
import net.minecraft.component.type.AttributeModifierSlot;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.recipe.Ingredient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.function.BiConsumer;

/**
 * LES 5 ARMES DE MÊLÉE À MOVESET de Harbor.
 *
 * <p>Toutes sont des {@link SwordItem} (pour hériter du minage-toile,
 * du dig-speed épée et de l'affichage d'attaque) MAIS leur <b>feel</b> vient
 * entièrement de {@link MeleeCombat} : PvP façon 1.7 (voir le mixin
 * {@code PlayerAttackCooldownMixin} qui neutralise le cooldown 1.9 uniquement
 * pour ces armes), knockback fort et fiable, sweep, estoc perçant, backstab,
 * disableShield… + le feedback d'impact (hitstop / shake / particules / sons /
 * combos / crit / chiffres flottants).</p>
 *
 * <p>Chaque arme implémente {@link HarborWeapon} : c'est là que sont déclarés
 * les paramètres de moveset lus par {@link MeleeCombat}. La portée additionnelle
 * est un vrai modificateur d'attribut ({@code player.entity_interaction_range})
 * pour que le clic vanilla touche déjà de plus loin.</p>
 */
public final class HarborWeapons {

    private HarborWeapons() {}

    // ─────────────────────────────────────────────────────────────────
    // Contrat de moveset : chaque arme expose ses paramètres de combat.
    // ─────────────────────────────────────────────────────────────────

    /** Interface portée par chaque arme : ses paramètres de feel/moveset. */
    public interface HarborWeapon {
        /** force du recul infligé (blocs) — {@link net.minecraft.entity.LivingEntity#takeKnockback}. */
        float knockback();
        /** balaie plusieurs cibles autour du point d'impact (léger). */
        boolean sweep();
        /** rayon du sweep (blocs) — ignoré si {@link #sweep()} est faux. */
        default float sweepRange() { return 2.2f; }
        /** dégâts bonus « perçants » (estoc) ignorant en pratique une part d'armure. */
        default float pierceBonus() { return 0f; }
        /** multiplicateur de dégâts quand on frappe DANS LE DOS (0 = pas de backstab). */
        default float backstabMult() { return 0f; }
        /** brise/désactive le bouclier de la cible (battleaxe). */
        default boolean disableShield() { return false; }
        /** multiplicateur de dégâts sur coup critique (saut/chute). */
        default float critMult() { return 1.5f; }
        /** dégâts bonus additionnés PAR palier de combo (plafonné par {@link MeleeCombat}). */
        default float comboStep() { return 0.5f; }
        /** arme lourde → hitstop/shake renforcés côté client. */
        default boolean heavy() { return false; }
        /** son d'impact « plein » (feedback fort). */
        default SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_STRONG; }
        /** cooldown (ticks) de la CAPACITÉ clic droit, posé via l'ItemCooldownManager. */
        default int abilityCooldownTicks() { return 100; }
    }

    /**
     * Boilerplate partagé du clic droit : refuse si l'arme est en cooldown, sinon
     * exécute la capacité côté serveur puis pose le cooldown (visible sur l'icône).
     * Renvoie {@code success} pour animer le bras des deux côtés.
     */
    private static <T extends Item & HarborWeapon> TypedActionResult<ItemStack> triggerAbility(
            World world, PlayerEntity user, Hand hand, T weapon,
            BiConsumer<ServerWorld, ServerPlayerEntity> ability) {
        ItemStack stack = user.getStackInHand(hand);
        if (user.getItemCooldownManager().isCoolingDown(weapon)) {
            return TypedActionResult.pass(stack);
        }
        if (world instanceof ServerWorld sw && user instanceof ServerPlayerEntity sp) {
            ability.accept(sw, sp);
            user.getItemCooldownManager().set(weapon, weapon.abilityCooldownTicks());
        }
        return TypedActionResult.success(stack);
    }

    // ─────────────────────────────────────────────────────────────────
    // Matériau custom (pattern HarborOres) : robuste, enchantabilité correcte.
    // ─────────────────────────────────────────────────────────────────
    private record WeaponMaterial(int durability, float speed, float attackDamage,
                                  int enchantability, Item repair) implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_IRON_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() { return Ingredient.ofItems(repair); }
    }

    // matériau commun aux 5 armes (réparation au lingot de fer, solide)
    private static final ToolMaterial MAT =
            new WeaponMaterial(760, 6.0f, 3.0f, 18, net.minecraft.item.Items.IRON_INGOT);

    public static Item LONGSWORD, RAPIER, DAGGER, BATTLEAXE, LANCE;

    public static void init() {
        // dmg = dégâts d'attaque de BASE (le +1 de la main est ajouté par Minecraft),
        // speed = vitesse d'attaque (ignorée pour le cooldown grâce au mixin 1.7,
        //         mais laissée cohérente pour l'affichage), reach = portée en +.
        LONGSWORD = register("longsword", new LongswordItem(MAT,
                settings(6, -2.6f, 1.0f)));
        RAPIER = register("rapier", new RapierItem(MAT,
                settings(4, -2.0f, 0.0f)));
        DAGGER = register("dagger", new DaggerItem(MAT,
                settings(3, -1.6f, 0.0f)));
        BATTLEAXE = register("battleaxe", new BattleaxeItem(MAT,
                settings(9, -3.0f, 0.0f)));
        LANCE = register("lance", new LanceItem(MAT,
                settings(5, -2.8f, 2.0f)));

        // onglet créatif Harbor existant
        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(LONGSWORD);
            entries.add(RAPIER);
            entries.add(DAGGER);
            entries.add(BATTLEAXE);
            entries.add(LANCE);
        });
    }

    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }

    /**
     * Construit les modificateurs d'attribut : dégâts + vitesse d'attaque (comme
     * {@link SwordItem#createAttributeModifiers}) PLUS un bonus de portée d'attaque
     * quand {@code reach > 0} (longsword +1, lance +2).
     */
    private static Item.Settings settings(int damage, float speed, float reach) {
        var builder = AttributeModifiersComponent.builder()
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        new EntityAttributeModifier(Item.BASE_ATTACK_DAMAGE_MODIFIER_ID,
                                damage, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        new EntityAttributeModifier(Item.BASE_ATTACK_SPEED_MODIFIER_ID,
                                speed, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND);
        if (reach > 0f) {
            builder.add(EntityAttributes.PLAYER_ENTITY_INTERACTION_RANGE,
                    new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "weapon_reach"),
                            reach, EntityAttributeModifier.Operation.ADD_VALUE),
                    AttributeModifierSlot.MAINHAND);
        }
        return new Item.Settings().attributeModifiers(builder.build());
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Les 5 sous-classes — uniquement des paramètres de moveset.
    // ═══════════════════════════════════════════════════════════════════

    /**
     * ÉPÉE LONGUE : dégâts élevés, portée +1, léger sweep multi-cibles, knockback moyen.
     * <b>Capacité (clic droit)</b> : TOURBILLON — spin AoE 360°, ~3 blocs, knockback radial (6 s).
     */
    public static final class LongswordItem extends SwordItem implements HarborWeapon {
        public LongswordItem(ToolMaterial mat, Settings s) { super(mat, s); }
        @Override public float knockback() { return 0.9f; }
        @Override public boolean sweep() { return true; }
        @Override public float sweepRange() { return 2.6f; }
        @Override public SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP; }
        @Override public int abilityCooldownTicks() { return 120; }   // 6 s
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            return triggerAbility(world, user, hand, this, (w, p) -> WeaponAbilities.whirlwind(w, p, this));
        }
    }

    /**
     * RAPIÈRE : rapide, dégâts moyens, estoc perçant (ignore une part d'armure), faible knockback.
     * <b>Capacité (clic droit)</b> : FENTE — dash avant ~4 blocs + estoc perçant qui traverse (4 s).
     */
    public static final class RapierItem extends SwordItem implements HarborWeapon {
        public RapierItem(ToolMaterial mat, Settings s) { super(mat, s); }
        @Override public float knockback() { return 0.3f; }
        @Override public boolean sweep() { return false; }
        @Override public float pierceBonus() { return 3.0f; }
        @Override public SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_STRONG; }
        @Override public int abilityCooldownTicks() { return 80; }    // 4 s
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            return triggerAbility(world, user, hand, this, (w, p) -> WeaponAbilities.lunge(w, p, this));
        }
    }

    /**
     * DAGUE : très rapide, faibles dégâts, backstab (bonus dans le dos).
     * <b>Capacité (clic droit)</b> : LANCER — projectile hitscan rapide avec traînée (5 s).
     */
    public static final class DaggerItem extends SwordItem implements HarborWeapon {
        public DaggerItem(ToolMaterial mat, Settings s) { super(mat, s); }
        @Override public float knockback() { return 0.35f; }
        @Override public boolean sweep() { return false; }
        @Override public float backstabMult() { return 1.75f; }
        @Override public float comboStep() { return 0.8f; }   // récompense le spam rapide
        @Override public SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_WEAK; }
        @Override public int abilityCooldownTicks() { return 100; }   // 5 s
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            return triggerAbility(world, user, hand, this, (w, p) -> WeaponAbilities.throwDagger(w, p, this));
        }
    }

    /**
     * HACHE DE GUERRE : gros dégâts + GROS knockback + disableShield, pose 2 mains.
     * <b>Capacité (clic droit)</b> : FRAPPE AU SOL — onde de choc AoE + brise-bouclier (8 s).
     */
    public static final class BattleaxeItem extends SwordItem implements HarborWeapon {
        public BattleaxeItem(ToolMaterial mat, Settings s) { super(mat, s); }
        @Override public float knockback() { return 1.8f; }
        @Override public boolean sweep() { return false; }
        @Override public boolean disableShield() { return true; }
        @Override public boolean heavy() { return true; }
        @Override public float critMult() { return 1.8f; }
        @Override public SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_CRIT; }
        @Override public int abilityCooldownTicks() { return 160; }   // 8 s
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            return triggerAbility(world, user, hand, this, (w, p) -> WeaponAbilities.slam(w, p, this));
        }
    }

    /**
     * LANCE : grande portée +2, estoc, knockback léger.
     * <b>Capacité (clic droit)</b> : CHARGE — ruée avant qui transperce la 1re cible (6 s).
     */
    public static final class LanceItem extends SwordItem implements HarborWeapon {
        public LanceItem(ToolMaterial mat, Settings s) { super(mat, s); }
        @Override public float knockback() { return 0.5f; }
        @Override public boolean sweep() { return false; }
        @Override public float pierceBonus() { return 1.5f; }
        @Override public SoundEvent hitSound() { return SoundEvents.ENTITY_PLAYER_ATTACK_STRONG; }
        @Override public int abilityCooldownTicks() { return 120; }   // 6 s
        @Override public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            return triggerAbility(world, user, hand, this, (w, p) -> WeaponAbilities.charge(w, p, this));
        }
    }
}
