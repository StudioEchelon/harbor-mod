package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.item.FishingRodItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.EntityTypeTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Enchantements Émeraude — famille verte data-driven (data/harbor/enchantment/*)
 * dont les effets custom sont appliqués ici, côté serveur.
 */
public final class EmeraldEnchants {

    public static final RegistryKey<Enchantment> PIED_MARIN = key("pied_marin");
    public static final RegistryKey<Enchantment> SOUFFLE_ABYSSE = key("souffle_abysse");
    public static final RegistryKey<Enchantment> HARPON = key("harpon");
    public static final RegistryKey<Enchantment> NAGE_REQUIN = key("nage_requin");
    public static final RegistryKey<Enchantment> MAIN_PECHEUR = key("main_pecheur");
    public static final RegistryKey<Enchantment> ECUME = key("ecume");
    public static final RegistryKey<Enchantment> POIGNE_KRAKEN = key("poigne_kraken");
    public static final RegistryKey<Enchantment> ECLAT_CORALLIEN = key("eclat_corallien");
    public static final RegistryKey<Enchantment> CHAROGNARD = key("charognard");
    // « Vent arrière » (vent_arriere) RETIRÉ : son seul effet était d'accélérer
    // le raft-entité, supprimé avec tout le système de navigation. Un enchant
    // sans effet est pire qu'absent — définition data-driven et libellés retirés.
    public static final RegistryKey<Enchantment> PEAU_MEDUSE = key("peau_meduse");
    public static final RegistryKey<Enchantment> SANG_FROID = key("sang_froid");
    public static final RegistryKey<Enchantment> SIRENE = key("sirene");
    public static final RegistryKey<Enchantment> TRESORIER = key("tresorier");
    public static final RegistryKey<Enchantment> SECOND_SOUFFLE = key("second_souffle");

    /** les 14, pour le tirage aléatoire du livre. */
    public static final List<RegistryKey<Enchantment>> ALL = List.of(
            PIED_MARIN, SOUFFLE_ABYSSE, HARPON, NAGE_REQUIN, MAIN_PECHEUR,
            ECUME, POIGNE_KRAKEN, ECLAT_CORALLIEN, CHAROGNARD,
            PEAU_MEDUSE, SANG_FROID, SIRENE, TRESORIER, SECOND_SOUFFLE);

    /** objets mis de côté à la mort (Poigne du kraken), rendus au respawn. */
    private static final Map<UUID, List<ItemStack>> KEPT = new HashMap<>();
    /** cooldown de Second souffle (tick serveur de fin). */
    private static final Map<UUID, Long> SECOND_WIND_CD = new HashMap<>();
    /** garde anti-récursion pour les dégâts renvoyés/bonus. */
    private static boolean reentrant = false;

    private EmeraldEnchants() {}

    private static RegistryKey<Enchantment> key(String name) {
        return RegistryKey.of(RegistryKeys.ENCHANTMENT, Identifier.of(Harbor.MOD_ID, name));
    }

    /** niveau d'un enchant sur un stack précis. */
    public static int level(ItemStack stack, RegistryKey<Enchantment> key, ServerWorld world) {
        RegistryEntry<Enchantment> e = entry(world, key);
        return e == null ? 0 : EnchantmentHelper.getLevel(e, stack);
    }

    /** niveau max sur tout l'équipement porté. */
    public static int equipLevel(LivingEntity entity, RegistryKey<Enchantment> key) {
        if (!(entity.getWorld() instanceof ServerWorld world)) return 0;
        RegistryEntry<Enchantment> e = entry(world, key);
        return e == null ? 0 : EnchantmentHelper.getEquipmentLevel(e, entity);
    }

    private static RegistryEntry<Enchantment> entry(ServerWorld world, RegistryKey<Enchantment> key) {
        return world.getRegistryManager().get(RegistryKeys.ENCHANTMENT)
                .getEntry(key.getValue()).orElse(null);
    }

    // ── hooks pour les autres systèmes ────────────────────────────────

    /** Sang froid : profondeur sûre supplémentaire (pression). */
    public static int extraSafeDepth(ServerPlayerEntity pl) {
        return equipLevel(pl, SANG_FROID) * 20;   // +20 m par niveau
    }

    /** Trésorier : multiplicateur de vente au marché. */
    public static float treasurerBonus(ServerPlayerEntity pl) {
        return 1f + 0.10f * equipLevel(pl, TRESORIER);
    }

    // ── init ──────────────────────────────────────────────────────────

    public static void init() {
        Perf.tick("ench-emeraude", srv -> {
            for (ServerPlayerEntity pl : srv.getPlayerManager().getPlayerList()) {
                tickPlayer(pl);
            }
        });

        // Harpon (dégâts + contre l'aquatique), Peau de méduse (renvoi),
        // Second souffle (régén sous 3 cœurs).
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (reentrant || blocked || !(entity.getWorld() instanceof ServerWorld world)) return;

            // Harpon : l'attaquant inflige un bonus aux créatures aquatiques
            if (source.getAttacker() instanceof ServerPlayerEntity atk && isAquatic(entity)) {
                int lvl = level(atk.getMainHandStack(), HARPON, world);
                if (lvl > 0) {
                    reentrant = true;
                    entity.damage(atk.getDamageSources().playerAttack(atk), 1.5f * lvl);
                    reentrant = false;
                }
            }

            // Peau de méduse : renvoie une partie des dégâts de contact
            if (entity instanceof ServerPlayerEntity victim
                    && source.getAttacker() instanceof LivingEntity attacker
                    && source.getSource() == attacker) {   // contact direct uniquement
                int lvl = equipLevel(victim, PEAU_MEDUSE);
                if (lvl > 0 && taken > 0) {
                    reentrant = true;
                    attacker.damage(victim.getDamageSources().thorns(victim),
                            Math.max(1f, taken * 0.15f * lvl));
                    reentrant = false;
                    world.spawnParticles(ParticleTypes.CRIT, attacker.getX(),
                            attacker.getBodyY(0.5), attacker.getZ(), 4, 0.2, 0.2, 0.2, 0.05);
                }
            }

            // Second souffle : régén courte quand la vie passe sous 3 cœurs
            if (entity instanceof ServerPlayerEntity pl && pl.getHealth() < 6f) {
                int lvl = equipLevel(pl, SECOND_SOUFFLE);
                long now = world.getServer().getTicks();
                if (lvl > 0 && SECOND_WIND_CD.getOrDefault(pl.getUuid(), 0L) <= now) {
                    SECOND_WIND_CD.put(pl.getUuid(), now + 20L * 60);   // cooldown 60 s
                    pl.addStatusEffect(new StatusEffectInstance(
                            StatusEffects.REGENERATION, 20 * (2 + lvl), 1, false, true));
                    world.spawnParticles(ParticleTypes.HEART,
                            pl.getX(), pl.getBodyY(0.8), pl.getZ(), 5, 0.3, 0.3, 0.3, 0.02);
                }
            }
        });

        // Poigne du kraken : les objets enchantés sont gardés à la mort
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity pl
                    && entity.getWorld() instanceof ServerWorld world
                    && !world.getGameRules().getBoolean(net.minecraft.world.GameRules.KEEP_INVENTORY)) {
                List<ItemStack> kept = new ArrayList<>();
                var inv = pl.getInventory();
                for (int i = 0; i < inv.size(); i++) {
                    ItemStack st = inv.getStack(i);
                    if (!st.isEmpty() && level(st, POIGNE_KRAKEN, world) > 0) {
                        kept.add(st.copy());
                        inv.setStack(i, ItemStack.EMPTY);
                    }
                }
                if (!kept.isEmpty()) KEPT.put(pl.getUuid(), kept);
            }
            return true;
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPl, newPl, alive) -> {
            List<ItemStack> kept = KEPT.remove(newPl.getUuid());
            if (kept != null) for (ItemStack st : kept) {
                if (!newPl.getInventory().insertStack(st)) newPl.dropItem(st, false);
            }
        });

        // Charognard + Trésorier : butin bonus sur les kills
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(source.getAttacker() instanceof ServerPlayerEntity killer)
                    || !(entity.getWorld() instanceof ServerWorld world)) return;
            var rnd = world.random;

            // Charognard : loot ++ sur les pilleurs (mouettes/gloutons) et mobs de mer
            int scav = level(killer.getMainHandStack(), CHAROGNARD, world);
            if (scav > 0 && (isRaider(entity) || isSeaMob(entity))) {
                if (rnd.nextFloat() < 0.30f * scav) {
                    drop(world, entity, new ItemStack(Items.PRISMARINE_SHARD, 1 + rnd.nextInt(scav)));
                }
                if (rnd.nextFloat() < 0.15f * scav) {
                    drop(world, entity, new ItemStack(rnd.nextBoolean() ? Items.COD : Items.STRING,
                            1 + rnd.nextInt(2)));
                }
            }

            // Trésorier : chance d'émeraudes en plus sur n'importe quel mob hostile
            int tre = equipLevel(killer, TRESORIER);
            if (tre > 0 && entity instanceof MobEntity && rnd.nextFloat() < 0.08f * tre) {
                drop(world, entity, new ItemStack(Items.EMERALD, 1));
            }
        });
    }

    // ── boucle par joueur ─────────────────────────────────────────────

    private static void tickPlayer(ServerPlayerEntity pl) {
        if (!(pl.getWorld() instanceof ServerWorld world) || pl.isSpectator()) return;
        long t = world.getTime();

        // Écume : marche brièvement sur l'eau en sprint (chaque tick, léger).
        // PERF : tests de fluide (lecture de bloc, quasi gratuits) AVANT
        // equipLevel (résolution registre + scan des 6 slots d'équipement).
        if (pl.isSprinting() && !pl.isSubmergedInWater()) {
            var feet = pl.getBlockPos();
            if (world.getFluidState(feet).isIn(net.minecraft.registry.tag.FluidTags.WATER)
                    && world.getFluidState(feet.up()).isEmpty()
                    && equipLevel(pl, ECUME) > 0) {
                Vec3d v = pl.getVelocity();
                pl.setVelocity(v.x, Math.max(v.y, 0.08), v.z);
                pl.fallDistance = 0;
                pl.velocityModified = true;
                if (t % 4 == 0) {
                    world.spawnParticles(ParticleTypes.SPLASH,
                            pl.getX(), pl.getY() + 0.1, pl.getZ(), 3, 0.2, 0.0, 0.2, 0.05);
                }
            }
        }

        if (t % 20 != 0) return;   // le reste : 1×/s, pas cher

        // Souffle d'abysse : l'air remonte pendant la plongée
        int breath = equipLevel(pl, SOUFFLE_ABYSSE);
        if (breath > 0 && pl.isSubmergedInWater() && pl.getAir() < pl.getMaxAir()) {
            pl.setAir(Math.min(pl.getMaxAir(), pl.getAir() + 12 * breath));
        }

        // Nage du requin : vitesse de nage
        int shark = equipLevel(pl, NAGE_REQUIN);
        if (shark > 0 && pl.isTouchingWater()) {
            pl.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.DOLPHINS_GRACE, 45, shark - 1, false, false));
        }

        // Éclat corallien : lumière en plongée
        if (equipLevel(pl, ECLAT_CORALLIEN) > 0 && pl.isSubmergedInWater()) {
            pl.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.NIGHT_VISION, 15 * 20, 0, false, false));
            world.spawnParticles(ParticleTypes.GLOW,
                    pl.getX(), pl.getEyeY(), pl.getZ(), 2, 0.4, 0.4, 0.4, 0.01);
        }

        // Pied marin : vitesse sur le pont (bloc en bois au-dessus de l'océan)
        int sea = equipLevel(pl, PIED_MARIN);
        if (sea > 0 && !pl.isTouchingWater() && onWoodDeck(world, pl)) {
            pl.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.SPEED, 45, Math.min(1, sea - 1), false, false));
        }

        // Main du pêcheur : chance (le luck booste les tables de pêche vanilla)
        if (pl.getMainHandStack().getItem() instanceof FishingRodItem) {
            int fish = level(pl.getMainHandStack(), MAIN_PECHEUR, world);
            if (fish > 0) {
                pl.addStatusEffect(new StatusEffectInstance(
                        StatusEffects.LUCK, 45, fish - 1, false, false));
            }
        }

        // Sirène : les poissons hostiles proches lâchent la cible
        if (equipLevel(pl, SIRENE) > 0) {
            for (MobEntity mob : world.getEntitiesByClass(MobEntity.class,
                    pl.getBoundingBox().expand(24), m -> m.getTarget() == pl && isHostileFish(m))) {
                mob.setTarget(null);
            }
        }
    }

    // ── petits prédicats ──────────────────────────────────────────────

    private static boolean isAquatic(LivingEntity e) {
        return e.getType().isIn(EntityTypeTags.AQUATIC)
                || e instanceof gg.echelon.harbor.entity.SharkEntity
                || e instanceof gg.echelon.harbor.entity.KrakenEntity
                || e instanceof gg.echelon.harbor.entity.MuncherFishEntity
                || e instanceof gg.echelon.harbor.entity.LanternfishEntity
                || e instanceof gg.echelon.harbor.entity.AbyssAnglerEntity;
    }

    private static boolean isRaider(LivingEntity e) {
        return e instanceof gg.echelon.harbor.entity.SeagullEntity
                || e instanceof gg.echelon.harbor.entity.MuncherFishEntity;
    }

    private static boolean isSeaMob(LivingEntity e) {
        return isAquatic(e)
                || e instanceof gg.echelon.harbor.entity.SeaCreeperEntity
                || e instanceof gg.echelon.harbor.entity.SeaArcherEntity
                || e instanceof gg.echelon.harbor.entity.SeaEndermanEntity
                || e instanceof net.minecraft.entity.mob.DrownedEntity
                || e instanceof net.minecraft.entity.mob.GuardianEntity;
    }

    private static boolean isHostileFish(MobEntity m) {
        return m instanceof gg.echelon.harbor.entity.SharkEntity
                || m instanceof gg.echelon.harbor.entity.MuncherFishEntity
                || m instanceof net.minecraft.entity.mob.GuardianEntity;
    }

    /** debout sur du bois avec de l'eau pas loin dessous = pont de raft. */
    private static boolean onWoodDeck(ServerWorld world, ServerPlayerEntity pl) {
        var under = pl.getBlockPos().down();
        if (!world.getBlockState(under).isIn(net.minecraft.registry.tag.BlockTags.PLANKS)
                && !world.getBlockState(under).isIn(net.minecraft.registry.tag.BlockTags.LOGS)
                && !world.getBlockState(under).isIn(net.minecraft.registry.tag.BlockTags.WOODEN_SLABS)) {
            return false;
        }
        for (int d = 1; d <= 4; d++) {
            if (!world.getFluidState(under.down(d)).isEmpty()) return true;
        }
        return false;
    }

    private static void drop(ServerWorld world, Entity at, ItemStack stack) {
        world.spawnEntity(new ItemEntity(world, at.getX(), at.getY() + 0.3, at.getZ(), stack));
    }
}
