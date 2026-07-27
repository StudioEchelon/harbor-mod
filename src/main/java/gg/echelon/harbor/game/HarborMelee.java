package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborOres;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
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
import net.minecraft.item.Items;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.item.tooltip.TooltipType;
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
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MÊLÉE LOURDE — 8 armes à VRAIES mécaniques, combat vanilla 1.9 assumé
 * (attributs réels, cooldown 1.9 actif — comme {@link ZirconWeapons}, PAS le
 * moveset 1.7 de {@link MeleeCombat}).
 *
 * <ul>
 *   <li><b>Marteaux de guerre</b> (fer / zircon / sphène) — <b>DEUX MAINS</b> :
 *       tant qu'on en tient un, la main secondaire est verrouillée (bouclier,
 *       nourriture, pose de bloc, interaction : tout est annulé côté main gauche).
 *       Frappe très lente, dégâts énormes, <b>AOE au sol</b> autour de la cible
 *       avec gros recul, et malus de déplacement en main.</li>
 *   <li><b>Lances</b> (fer / zircon / sphène) — allonge +2,0 à +2,5 blocs
 *       ({@code PLAYER_ENTITY_INTERACTION_RANGE} : le SEUL attribut de portée
 *       d'attaque en 1.21.1), dégâts moyens, et <b>+50 % de dégâts si le joueur
 *       SPRINTE</b> au moment du coup (coup de charge).</li>
 *   <li><b>Fouets</b> (cuir / zircon) — allonge ~5 blocs au total, dégâts faibles,
 *       mais <b>contrôle</b> : la cible est tirée vers le joueur et étourdie
 *       (Lenteur IV, 1 s), cooldown 1,5 s entre deux claquements, claquement
 *       sonore + traînée de particules le long de la trajectoire.</li>
 * </ul>
 *
 * <p>Les bonus sont appliqués APRÈS le coup vanilla via
 * {@link ServerLivingEntityEvents#AFTER_DAMAGE} (garde ré-entrante : notre dégât
 * bonus ne re-déclenche pas l'event), pattern {@link ZirconWeapons}.</p>
 */
public final class HarborMelee {

    private HarborMelee() {}

    // ─────────────────────────────────────────────────────────────────
    // Matériaux (réparation lazy : les items cibles peuvent être
    // enregistrés APRÈS nous — getRepairIngredient() n'est lu qu'à l'usage).
    // ─────────────────────────────────────────────────────────────────
    private record Mat(int durability, float speed, float attackDamage,
                       int enchantability, java.util.function.Supplier<Item> repair)
            implements ToolMaterial {
        @Override public int getDurability() { return durability; }
        @Override public float getMiningSpeedMultiplier() { return speed; }
        @Override public float getAttackDamage() { return attackDamage; }
        @Override public TagKey<Block> getInverseTag() { return BlockTags.INCORRECT_FOR_IRON_TOOL; }
        @Override public int getEnchantability() { return enchantability; }
        @Override public Ingredient getRepairIngredient() {
            Item i = repair.get();
            return i == null ? Ingredient.ofItems(Items.IRON_INGOT) : Ingredient.ofItems(i);
        }
    }

    private static final ToolMaterial IRON_MAT =
            new Mat(720, 6.0f, 3.0f, 14, () -> Items.IRON_INGOT);
    private static final ToolMaterial ZIRCON_MAT =
            new Mat(920, 6.5f, 3.5f, 20, () -> HarborBlocks.ZIRCON_INGOT);
    private static final ToolMaterial SPHENE_MAT =
            new Mat(1050, 6.5f, 4.0f, 30, () -> HarborOres.SPHENE == null ? null : HarborOres.SPHENE.gem());

    // ── réglages partagés ────────────────────────────────────────────
    /** cooldown du contrôle de fouet : 1,5 s. */
    private static final int WHIP_COOLDOWN_TICKS = 30;
    /** durée de l'étourdissement (Lenteur IV). */
    private static final int WHIP_STUN_TICKS = 20;

    public static Item IRON_WARHAMMER, ZIRCON_WARHAMMER, SPHENE_WARHAMMER;
    public static Item IRON_SPEAR, ZIRCON_SPEAR, SPHENE_SPEAR;
    public static Item LEATHER_WHIP, ZIRCON_WHIP;

    /** garde ré-entrante : nos dégâts bonus/AOE ne re-déclenchent pas AFTER_DAMAGE. */
    private static boolean reentrant = false;

    /** dernier claquement de fouet par joueur (tick serveur). */
    private static final Map<UUID, Long> WHIP_LAST = new HashMap<>();

    public static void init() {
        // (dégâts de BASE — Minecraft ajoute +1 pour la main ; vitesse = modificateur,
        //  base joueur 4.0 → épée vanilla −2.4 = 1.6 attaque/s)
        IRON_WARHAMMER = register("iron_warhammer", new WarhammerItem(IRON_MAT,
                settings(9f, -3.4f, 0f, -0.15f), 2.5f, 0.50f, 0.9f));      // 10 dmg, 0.6/s
        ZIRCON_WARHAMMER = register("zircon_warhammer", new WarhammerItem(ZIRCON_MAT,
                settings(11f, -3.3f, 0f, -0.13f), 2.8f, 0.55f, 1.1f));     // 12 dmg, 0.7/s
        SPHENE_WARHAMMER = register("sphene_warhammer", new WarhammerItem(SPHENE_MAT,
                settings(13f, -3.2f, 0f, -0.11f), 3.0f, 0.60f, 1.3f));     // 14 dmg, 0.8/s

        IRON_SPEAR = register("iron_spear", new SpearItem(IRON_MAT,
                settings(5f, -2.8f, 2.00f, 0f)));                          // 6 dmg, 1.2/s, +2,00 bloc
        ZIRCON_SPEAR = register("zircon_spear", new SpearItem(ZIRCON_MAT,
                settings(6f, -2.8f, 2.25f, 0f)));                          // 7 dmg, 1.2/s, +2,25 bloc
        SPHENE_SPEAR = register("sphene_spear", new SpearItem(SPHENE_MAT,
                settings(7f, -2.9f, 2.50f, -0.04f)));                      // 8 dmg, 1.1/s, +2,50 bloc

        LEATHER_WHIP = register("leather_whip", new WhipItem(IRON_MAT,
                settings(2f, -2.4f, 2.00f, 0f), 0.45f, 2));                // 3 dmg, 1.6/s, portée 5,0
        ZIRCON_WHIP = register("zircon_whip", new WhipItem(ZIRCON_MAT,
                settings(3f, -2.4f, 2.20f, 0f), 0.60f, 3));                // 4 dmg, 1.6/s, portée 5,2

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(IRON_WARHAMMER);
            entries.add(ZIRCON_WARHAMMER);
            entries.add(SPHENE_WARHAMMER);
            entries.add(IRON_SPEAR);
            entries.add(ZIRCON_SPEAR);
            entries.add(SPHENE_SPEAR);
            entries.add(LEATHER_WHIP);
            entries.add(ZIRCON_WHIP);
        });

        registerTwoHandedLock();
        registerHitEffects();

        // FUITE : cooldown de fouet transient — purgé au départ du joueur.
        ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, srv) -> WHIP_LAST.remove(handler.player.getUuid()));
    }

    // ─────────────────────────────────────────────────────────────────
    // DEUX MAINS : la main secondaire est morte tant qu'on tient un marteau.
    // (bouclier, bouffe, potion, pose de bloc, interaction entité)
    // ─────────────────────────────────────────────────────────────────
    private static boolean offhandLocked(net.minecraft.entity.player.PlayerEntity player, Hand hand) {
        return hand == Hand.OFF_HAND && player.getMainHandStack().getItem() instanceof WarhammerItem;
    }

    private static void warn(net.minecraft.entity.player.PlayerEntity player) {
        if (!player.getWorld().isClient) {
            player.sendMessage(Text.literal("§8✋ §7Arme à deux mains — main gauche bloquée"), true);
        }
    }

    private static void registerTwoHandedLock() {
        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (offhandLocked(player, hand)) {
                warn(player);
                return TypedActionResult.fail(player.getStackInHand(hand));
            }
            return TypedActionResult.pass(player.getStackInHand(hand));
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (offhandLocked(player, hand)) { warn(player); return ActionResult.FAIL; }
            return ActionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (offhandLocked(player, hand)) { warn(player); return ActionResult.FAIL; }
            return ActionResult.PASS;
        });
    }

    // ─────────────────────────────────────────────────────────────────
    // Effets APRÈS le coup vanilla (AOE marteau / charge lance / fouet)
    // ─────────────────────────────────────────────────────────────────
    private static void registerHitEffects() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            // coup de mêlée DIRECT d'un joueur (pas une flèche, pas une explosion)
            if (!(source.getAttacker() instanceof ServerPlayerEntity attacker)
                    || source.getSource() != attacker) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;

            Item held = attacker.getMainHandStack().getItem();

            if (held instanceof WarhammerItem hammer) {
                smash(world, attacker, entity, hammer, taken);
            } else if (held instanceof SpearItem && attacker.isSprinting()) {
                // coup de charge : +50 % du dégât réellement encaissé
                bonus(world, attacker, entity, taken * 0.5f);
                world.spawnParticles(ParticleTypes.CRIT,
                        entity.getX(), entity.getBodyY(0.6), entity.getZ(), 14, 0.3, 0.3, 0.3, 0.3);
                world.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                        SoundEvents.ENTITY_PLAYER_ATTACK_CRIT, SoundCategory.PLAYERS, 1.0f, 0.85f);
            } else if (held instanceof WhipItem whip) {
                crack(world, attacker, entity, whip);
            }
        });
    }

    /** MARTEAU : onde de choc au sol autour de la cible (dégâts partiels + gros recul). */
    private static void smash(ServerWorld world, ServerPlayerEntity attacker,
                              LivingEntity victim, WarhammerItem hammer, float taken) {
        double r = hammer.aoeRadius;
        Vec3d c = victim.getPos();

        // poussière au sol + son sourd
        world.spawnParticles(ParticleTypes.EXPLOSION, c.x, c.y + 0.1, c.z, 1, 0, 0, 0, 0);
        for (int i = 0; i < 26; i++) {
            double a = i / 26.0 * Math.PI * 2;
            world.spawnParticles(ParticleTypes.CLOUD,
                    c.x + Math.cos(a) * r, c.y + 0.15, c.z + Math.sin(a) * r,
                    1, 0.05, 0.02, 0.05, 0.01);
        }
        world.playSound(null, c.x, c.y, c.z, SoundEvents.ENTITY_IRON_GOLEM_ATTACK,
                SoundCategory.PLAYERS, 1.0f, 0.6f);

        List<LivingEntity> around = world.getEntitiesByClass(LivingEntity.class,
                Box.of(c.add(0, 1, 0), r * 2, r * 2 + 1, r * 2),
                e -> e.isAlive() && e != victim && e != attacker && e.squaredDistanceTo(victim) <= r * r);

        float splash = taken * hammer.aoeFraction;
        for (LivingEntity e : around) {
            bonus(world, attacker, e, splash);
            Vec3d away = e.getPos().subtract(c);
            if (away.lengthSquared() < 1e-4) away = new Vec3d(0.1, 0, 0);
            away = away.normalize();
            e.takeKnockback(hammer.knockback, -away.x, -away.z);
            e.velocityModified = true;
        }
        // la cible principale se prend aussi le recul lourd
        Vec3d dir = victim.getPos().subtract(attacker.getPos());
        if (dir.lengthSquared() > 1e-4) {
            dir = dir.normalize();
            victim.takeKnockback(hammer.knockback, -dir.x, -dir.z);
            victim.velocityModified = true;
        }
    }

    /** FOUET : traction vers le joueur + étourdissement, cooldown 1,5 s. */
    private static void crack(ServerWorld world, ServerPlayerEntity attacker,
                              LivingEntity victim, WhipItem whip) {
        long now = world.getTime();
        Long last = WHIP_LAST.get(attacker.getUuid());
        if (last != null && now - last < WHIP_COOLDOWN_TICKS) return;   // le coup passe, pas le contrôle
        WHIP_LAST.put(attacker.getUuid(), now);

        // traînée de particules le long de la trajectoire du claquement
        Vec3d from = attacker.getEyePos();
        Vec3d to = victim.getPos().add(0, victim.getHeight() * 0.6, 0);
        Vec3d step = to.subtract(from);
        int n = Math.max(4, (int) (step.length() * 3));
        for (int i = 1; i <= n; i++) {
            Vec3d p = from.add(step.multiply(i / (double) n));
            world.spawnParticles(ParticleTypes.CRIT, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
        }
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                SoundEvents.ITEM_TRIDENT_RIPTIDE_1.value(), SoundCategory.PLAYERS, 0.7f, 1.9f);
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, 1.0f, 1.8f);

        // traction : la cible glisse vers le joueur
        Vec3d pull = attacker.getPos().subtract(victim.getPos());
        if (pull.lengthSquared() > 1e-4) {
            pull = pull.normalize().multiply(whip.pull);
            victim.addVelocity(pull.x, 0.16, pull.z);
            victim.velocityModified = true;
        }
        // étourdissement bref (Lenteur forte)
        victim.addStatusEffect(new StatusEffectInstance(
                StatusEffects.SLOWNESS, WHIP_STUN_TICKS, whip.stunAmplifier));
    }

    /** dégât additionnel avec reset des i-frames (sinon absorbé) + garde ré-entrante. */
    private static void bonus(ServerWorld world, ServerPlayerEntity attacker,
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

    // ─────────────────────────────────────────────────────────────────
    // Items
    // ─────────────────────────────────────────────────────────────────

    /** marteau à deux mains : lourd, lent, onde de choc. */
    public static final class WarhammerItem extends SwordItem {
        final float aoeRadius;
        final float aoeFraction;
        final double knockback;

        WarhammerItem(ToolMaterial mat, Settings s, float aoeRadius, float aoeFraction, double knockback) {
            super(mat, s);
            this.aoeRadius = aoeRadius;
            this.aoeFraction = aoeFraction;
            this.knockback = knockback;
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            tooltip.add(Text.literal("✋ Deux mains — main gauche bloquée").formatted(Formatting.RED));
            tooltip.add(Text.literal("💥 Onde de choc : " + String.format("%.1f", aoeRadius)
                    + " blocs, " + Math.round(aoeFraction * 100) + " % des dégâts")
                    .formatted(Formatting.GOLD));
            tooltip.add(Text.literal("🐌 Frappe très lente, recul énorme").formatted(Formatting.GRAY));
        }
    }

    /** lance : allonge réelle + coup de charge en sprint. */
    public static final class SpearItem extends SwordItem {
        SpearItem(ToolMaterial mat, Settings s) { super(mat, s); }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            tooltip.add(Text.literal("🏇 Charge : +50 % de dégâts en sprint").formatted(Formatting.GOLD));
            tooltip.add(Text.literal("📏 Grande allonge").formatted(Formatting.GRAY));
        }
    }

    /** fouet : très longue allonge, dégâts faibles, contrôle. */
    public static final class WhipItem extends SwordItem {
        final double pull;
        final int stunAmplifier;

        WhipItem(ToolMaterial mat, Settings s, double pull, int stunAmplifier) {
            super(mat, s);
            this.pull = pull;
            this.stunAmplifier = stunAmplifier;
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            tooltip.add(Text.literal("🪢 Claquement : tire la cible + étourdit 1 s")
                    .formatted(Formatting.AQUA));
            tooltip.add(Text.literal("⏱ Contrôle toutes les 1,5 s · dégâts faibles")
                    .formatted(Formatting.GRAY));
        }
    }

    // ─────────────────────────────────────────────────────────────────
    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }

    /** dégâts + vitesse + allonge ({@code PLAYER_ENTITY_INTERACTION_RANGE}) + poids. */
    private static Item.Settings settings(float damage, float speed, float reach, float moveMul) {
        var b = AttributeModifiersComponent.builder()
                .add(EntityAttributes.GENERIC_ATTACK_DAMAGE,
                        new EntityAttributeModifier(Item.BASE_ATTACK_DAMAGE_MODIFIER_ID,
                                damage, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND)
                .add(EntityAttributes.GENERIC_ATTACK_SPEED,
                        new EntityAttributeModifier(Item.BASE_ATTACK_SPEED_MODIFIER_ID,
                                speed, EntityAttributeModifier.Operation.ADD_VALUE),
                        AttributeModifierSlot.MAINHAND);
        if (reach != 0f) {
            b.add(EntityAttributes.PLAYER_ENTITY_INTERACTION_RANGE,
                    new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "harbor_melee_reach"),
                            reach, EntityAttributeModifier.Operation.ADD_VALUE),
                    AttributeModifierSlot.MAINHAND);
        }
        if (moveMul != 0f) {
            b.add(EntityAttributes.GENERIC_MOVEMENT_SPEED,
                    new EntityAttributeModifier(Identifier.of(Harbor.MOD_ID, "harbor_melee_weight"),
                            moveMul, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
                    AttributeModifierSlot.MAINHAND);
        }
        return new Item.Settings().maxCount(1).attributeModifiers(b.build());
    }
}
