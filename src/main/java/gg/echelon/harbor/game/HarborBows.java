package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * LES 3 ARCS DE HARBOR — de vrais {@link BowItem} (flèches vanilla, enchantements
 * vanilla), différenciés par des mécaniques serveur, pas par des chiffres seuls.
 *
 * <ul>
 *   <li><b>Arc en ossements</b> — le palier honnête : +2 de dégâts de flèche et
 *       +12 % de vélocité par rapport à l'arc vanilla. Rien d'autre. Craft os +
 *       ficelle.</li>
 *   <li><b>Arc de marée</b> — ses flèches <b>RICOCHENT sur l'eau</b> (jusqu'à 3
 *       rebonds : le trait rase la surface au lieu de plonger) et frappent
 *       <b>+60 %</b> une cible qui est dans l'eau. Le tir de pont à pont.</li>
 *   <li><b>Arc du guetteur</b> — cadence lente (cooldown réel de 1,5 s entre deux
 *       tirs) mais trait très rapide (+45 % de vélocité, −55 % de dispersion) :
 *       le tir touché <b>MARQUE</b> la cible (Lueur 10 s, visible à travers les
 *       murs pour tout l'équipage).</li>
 * </ul>
 *
 * <p>Le ricochet est géré par un balayage serveur d'une petite liste de flèches
 * suivies (quelques entités au plus, purgées dès qu'elles se plantent) : pas de
 * type d'entité custom, donc pas de renderer client à écrire.</p>
 */
public final class HarborBows {

    private HarborBows() {}

    /** tag NBT posé sur les flèches d'arc de marée. */
    private static final String TAG_TIDE = "harbor_tide";
    /** tag NBT posé sur les flèches d'arc du guetteur. */
    private static final String TAG_SPOTTER = "harbor_spotter";

    /** nombre de ricochets par flèche de marée. */
    private static final int TIDE_BOUNCES = 3;
    /** bonus de dégâts de l'arc de marée sur une cible dans l'eau. */
    private static final float TIDE_WET_BONUS = 0.60f;
    /** durée du marquage du guetteur (10 s). */
    private static final int SPOTTER_GLOW_TICKS = 200;

    public static Item BONE_BOW, TIDE_BOW, SPOTTER_BOW;

    /** flèches de marée encore en vol (rebonds restants). */
    private static final class Skipper {
        final PersistentProjectileEntity arrow;
        int bounces = TIDE_BOUNCES;
        Skipper(PersistentProjectileEntity a) { this.arrow = a; }
    }
    private static final List<Skipper> SKIPPERS = new ArrayList<>();

    /** garde ré-entrante : le bonus « cible mouillée » ne se re-déclenche pas. */
    private static boolean reentrant = false;

    public static void init() {
        BONE_BOW = register("bone_bow", new HarborBowItem(
                new Item.Settings().maxDamage(340), 2.0f, 1.12f, 1.0f, 0, Kind.PLAIN));
        TIDE_BOW = register("tide_bow", new HarborBowItem(
                new Item.Settings().maxDamage(420), 1.5f, 1.05f, 1.0f, 0, Kind.TIDE));
        SPOTTER_BOW = register("spotter_bow", new HarborBowItem(
                new Item.Settings().maxDamage(460), 3.0f, 1.45f, 0.45f, 30, Kind.SPOTTER));

        ItemGroupEvents.modifyEntriesEvent(RegistryKey.of(RegistryKeys.ITEM_GROUP,
                Identifier.of(Harbor.MOD_ID, "harbor"))).register(entries -> {
            entries.add(BONE_BOW);
            entries.add(TIDE_BOW);
            entries.add(SPOTTER_BOW);
        });

        ServerTickEvents.END_SERVER_TICK.register(srv -> tickSkippers());

        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (reentrant || blocked || taken <= 0f) return;
            if (!(source.getSource() instanceof PersistentProjectileEntity arrow)) return;
            if (!(entity.getWorld() instanceof ServerWorld world)) return;

            if (arrow.getCommandTags().contains(TAG_SPOTTER)) {
                entity.addStatusEffect(new StatusEffectInstance(
                        StatusEffects.GLOWING, SPOTTER_GLOW_TICKS, 0));
                world.spawnParticles(ParticleTypes.END_ROD,
                        entity.getX(), entity.getBodyY(1.0), entity.getZ(), 8, 0.2, 0.2, 0.2, 0.02);
                if (source.getAttacker() instanceof ServerPlayerEntity sp) {
                    sp.sendMessage(Text.literal("§e👁 Cible marquée §7(10 s)"), true);
                }
            }
            if (arrow.getCommandTags().contains(TAG_TIDE) && entity.isTouchingWater()
                    && source.getAttacker() instanceof ServerPlayerEntity sp2) {
                reentrant = true;
                try {
                    entity.timeUntilRegen = 0;
                    entity.damage(world.getDamageSources().playerAttack(sp2), taken * TIDE_WET_BONUS);
                } finally {
                    reentrant = false;
                }
                world.spawnParticles(ParticleTypes.SPLASH,
                        entity.getX(), entity.getBodyY(0.7), entity.getZ(), 12, 0.3, 0.3, 0.3, 0.1);
            }
        });
    }

    /** ricochet : une flèche de marée qui touche l'eau en descendant rebondit. */
    private static void tickSkippers() {
        if (SKIPPERS.isEmpty()) return;
        Iterator<Skipper> it = SKIPPERS.iterator();
        while (it.hasNext()) {
            Skipper s = it.next();
            PersistentProjectileEntity a = s.arrow;
            Vec3d v = a.getVelocity();
            if (a.isRemoved() || s.bounces <= 0 || a.age > 300 || v.lengthSquared() < 0.02) {
                it.remove();
                continue;
            }
            if (!a.isTouchingWater() || v.y >= 0) continue;

            s.bounces--;
            a.setVelocity(v.x * 0.96, -v.y * 0.85, v.z * 0.96);
            a.velocityModified = true;
            a.setPosition(a.getX(), a.getY() + 0.25, a.getZ());
            if (a.getWorld() instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.SPLASH, a.getX(), a.getY(), a.getZ(),
                        10, 0.15, 0.05, 0.15, 0.08);
                sw.playSound(null, a.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                        SoundCategory.PLAYERS, 0.5f, 1.6f);
            }
        }
    }

    private enum Kind { PLAIN, TIDE, SPOTTER }

    /** arc paramétré : bonus de dégâts, vélocité, dispersion, cadence, mécanique. */
    private static final class HarborBowItem extends BowItem {
        private final float damageBonus;
        private final float velocityMul;
        private final float divergenceMul;
        private final int cooldownTicks;
        private final Kind kind;

        HarborBowItem(Settings settings, float damageBonus, float velocityMul,
                      float divergenceMul, int cooldownTicks, Kind kind) {
            super(settings);
            this.damageBonus = damageBonus;
            this.velocityMul = velocityMul;
            this.divergenceMul = divergenceMul;
            this.cooldownTicks = cooldownTicks;
            this.kind = kind;
        }

        @Override
        public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
            if (cooldownTicks > 0 && user.getItemCooldownManager().isCoolingDown(this)) {
                return TypedActionResult.fail(user.getStackInHand(hand));
            }
            return super.use(world, user, hand);
        }

        @Override
        public void onStoppedUsing(ItemStack stack, World world, LivingEntity user, int remaining) {
            super.onStoppedUsing(stack, world, user, remaining);
            if (cooldownTicks > 0 && user instanceof PlayerEntity p
                    && getMaxUseTime(stack, user) - remaining >= 4) {
                p.getItemCooldownManager().set(this, cooldownTicks);
            }
        }

        /** le trait part plus vite (ou plus droit) que sur l'arc vanilla. */
        @Override
        protected void shoot(LivingEntity shooter, ProjectileEntity projectile, int index,
                             float speed, float divergence, float yaw, LivingEntity target) {
            super.shoot(shooter, projectile, index, speed * velocityMul,
                    divergence * divergenceMul, yaw, target);
        }

        /** dégâts de base relevés + marquage de la flèche selon la mécanique. */
        @Override
        protected ProjectileEntity createArrowEntity(World world, LivingEntity shooter,
                                                     ItemStack weaponStack, ItemStack projectileStack,
                                                     boolean critical) {
            ProjectileEntity p = super.createArrowEntity(world, shooter, weaponStack, projectileStack, critical);
            if (p instanceof PersistentProjectileEntity arrow) {
                arrow.setDamage(arrow.getDamage() + damageBonus);
                switch (kind) {
                    case TIDE -> {
                        arrow.addCommandTag(TAG_TIDE);
                        if (!world.isClient) SKIPPERS.add(new Skipper(arrow));
                    }
                    case SPOTTER -> arrow.addCommandTag(TAG_SPOTTER);
                    case PLAIN -> { /* palier honnête : rien de plus */ }
                }
            }
            return p;
        }

        @Override
        public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
            switch (kind) {
                case PLAIN -> {
                    tooltip.add(Text.literal("🏹 +2 dégâts · +12 % de vélocité").formatted(Formatting.GOLD));
                    tooltip.add(Text.literal("Un cran au-dessus de l'arc simple.").formatted(Formatting.GRAY));
                }
                case TIDE -> {
                    tooltip.add(Text.literal("🌊 Ricoche 3 fois sur l'eau").formatted(Formatting.AQUA));
                    tooltip.add(Text.literal("💧 +60 % de dégâts sur une cible dans l'eau").formatted(Formatting.AQUA));
                }
                case SPOTTER -> {
                    tooltip.add(Text.literal("👁 Marque la cible (Lueur 10 s)").formatted(Formatting.YELLOW));
                    tooltip.add(Text.literal("🎯 +45 % de vélocité, tir très tendu").formatted(Formatting.GOLD));
                    tooltip.add(Text.literal("⏱ Cadence lente : 1,5 s entre deux tirs").formatted(Formatting.GRAY));
                }
            }
        }
    }

    private static Item register(String id, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(Harbor.MOD_ID, id), item);
    }
}
