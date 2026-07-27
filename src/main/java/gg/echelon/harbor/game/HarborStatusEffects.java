package gg.echelon.harbor.game;

import gg.echelon.harbor.Harbor;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;

/**
 * LES 4 EFFETS HARBOR — entièrement nouveaux, sans équivalent vanilla :
 * <ul>
 *   <li><b>Pieds Marins</b> : aucun ralentissement à la nage + régén légère en nageant ;</li>
 *   <li><b>Œil de la Profondeur</b> : vision nocturne sous l'eau + détection de trésors proches ;</li>
 *   <li><b>Sang de Requin</b> : esquive partielle des morsures de requins + rage courte après une touche ;</li>
 *   <li><b>Calme Plat</b> : purge périodiquement tout effet NÉGATIF (lune de sang incluse).</li>
 * </ul>
 * Ce sont des {@link StatusEffect} au sens plein (appliqués via
 * {@code addStatusEffect}, affichés dans l'inventaire/HUD vanilla) ; leur
 * LOGIQUE (pas de callback per-tick vanilla dédié ici) tourne dans une seule
 * boucle {@link Perf#tick} — cf. {@link #init()}.
 */
public final class HarborStatusEffects {

    public static RegistryEntry<StatusEffect> SEA_LEGS;
    public static RegistryEntry<StatusEffect> DEEP_EYE;
    public static RegistryEntry<StatusEffect> SHARK_BLOOD;
    public static RegistryEntry<StatusEffect> DEAD_CALM;

    private HarborStatusEffects() {}

    public static void init() {
        SEA_LEGS = Registry.registerReference(Registries.STATUS_EFFECT,
                Identifier.of(Harbor.MOD_ID, "sea_legs"),
                new StatusEffect(StatusEffectCategory.BENEFICIAL, 0x1FA9C4) {});
        DEEP_EYE = Registry.registerReference(Registries.STATUS_EFFECT,
                Identifier.of(Harbor.MOD_ID, "deep_eye"),
                new StatusEffect(StatusEffectCategory.BENEFICIAL, 0x0D2B4E) {});
        SHARK_BLOOD = Registry.registerReference(Registries.STATUS_EFFECT,
                Identifier.of(Harbor.MOD_ID, "shark_blood"),
                new StatusEffect(StatusEffectCategory.BENEFICIAL, 0xB3261E) {});
        DEAD_CALM = Registry.registerReference(Registries.STATUS_EFFECT,
                Identifier.of(Harbor.MOD_ID, "dead_calm"),
                new StatusEffect(StatusEffectCategory.BENEFICIAL, 0xC9C9C9) {});

        // ── logique de Sang de Requin : esquive + rage, câblée une fois ──
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayerEntity player)) return true;
            if (!player.hasStatusEffect(SHARK_BLOOD)) return true;
            if (!isShark(source.getAttacker())) return true;
            // 40% d'esquive totale sur les morsures de requins
            return player.getRandom().nextFloat() >= 0.4f;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
            if (damageTaken <= 0f) return;
            if (!(entity instanceof ServerPlayerEntity player)) return;
            if (!player.hasStatusEffect(SHARK_BLOOD)) return;
            if (!isShark(source.getAttacker())) return;
            // rage courte : Force I, 5 s
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 100, 0, true, true, true));
        });

        // ── logique de Pieds Marins / Œil de la Profondeur / Calme Plat ──
        Perf.tick("harbor-potions", HarborStatusEffects::tickEffects);
    }

    private static boolean isShark(net.minecraft.entity.Entity attacker) {
        return attacker instanceof gg.echelon.harbor.entity.SharkEntity
                || attacker instanceof gg.echelon.harbor.entity.BullSharkEntity
                || attacker instanceof gg.echelon.harbor.entity.HerbivoreSharkEntity;
    }

    private static void tickEffects(MinecraftServer server) {
        if (server.getTicks() % 20 != 0) return;   // 1×/s : ces effets sont doux, pas besoin de plus
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {

            if (p.hasStatusEffect(SEA_LEGS)) {
                boolean inWater = p.isTouchingWater() || p.isSubmergedInWater();
                if (inWater) {
                    // aucun ralentissement à la nage : Grâce du Dauphin silencieuse, réarmée en continu
                    p.addStatusEffect(new StatusEffectInstance(StatusEffects.DOLPHINS_GRACE, 40, 0,
                            true, false, false));
                    // régén légère en nageant
                    if (server.getTicks() % 40 == 0 && p.getHealth() < p.getMaxHealth()) {
                        p.heal(1.0f);
                    }
                }
            }

            if (p.hasStatusEffect(DEEP_EYE)) {
                boolean inWater = p.isTouchingWater() || p.isSubmergedInWater();
                if (inWater) {
                    p.addStatusEffect(new StatusEffectInstance(StatusEffects.NIGHT_VISION, 40, 0,
                            true, false, false));
                }
                if (server.getTicks() % 100 == 0) {
                    detectTreasure(p);
                }
            }

            if (p.hasStatusEffect(DEAD_CALM)) {
                // purge tout effet actif de catégorie NÉGATIVE (lune de sang incluse)
                p.getActiveStatusEffects().keySet().stream()
                        .filter(e -> e.value().getCategory() != StatusEffectCategory.BENEFICIAL
                                && e != DEAD_CALM.value() && e != SEA_LEGS.value()
                                && e != DEEP_EYE.value() && e != SHARK_BLOOD.value())
                        .toList()
                        .forEach(p::removeStatusEffect);
            }
        }
    }

    /** balaie un rayon de 24 blocs pour des coffres/caisses Harbor — indice au joueur. */
    private static void detectTreasure(ServerPlayerEntity p) {
        Box box = new Box(p.getBlockPos()).expand(24);
        net.minecraft.util.math.BlockPos nearest = null;
        double best = Double.MAX_VALUE;
        for (net.minecraft.util.math.BlockPos bp
                : net.minecraft.util.math.BlockPos.iterate(
                        net.minecraft.util.math.BlockPos.ofFloored(box.minX, box.minY, box.minZ),
                        net.minecraft.util.math.BlockPos.ofFloored(box.maxX, box.maxY, box.maxZ))) {
            var be = p.getServerWorld().getBlockEntity(bp);
            if (be instanceof gg.echelon.harbor.block.HarborChestBlockEntity
                    || be instanceof gg.echelon.harbor.block.CrateBlockEntity) {
                double d = bp.getSquaredDistance(p.getPos());
                if (d < best) { best = d; nearest = bp.toImmutable(); }
            }
        }
        if (nearest != null) {
            int dist = (int) Math.sqrt(best);
            p.sendMessage(Text.literal("§b◆ §fTrésor détecté §7— §f" + dist + " blocs"), true);
        }
    }
}
