package gg.echelon.harbor.game;

import gg.echelon.harbor.game.HarborWeapons.HarborWeapon;
import gg.echelon.harbor.network.MeleeHitPayload;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * CŒUR DU COMBAT DE MÊLÉE façon PvP 1.7 pour les armes {@link HarborWeapons}.
 *
 * <p>On intercepte l'attaque via {@link AttackEntityCallback} et on la traite
 * NOUS-MÊMES (puis on renvoie {@link ActionResult#FAIL} pour annuler le coup
 * vanilla, sinon la cible prendrait deux fois les dégâts) :</p>
 * <ul>
 *   <li>dégâts = attribut d'attaque du joueur (arme + force) → coups pleins au
 *       clic-spam grâce au mixin qui neutralise le cooldown 1.9 ;</li>
 *   <li>knockback fort & fiable via {@link LivingEntity#takeKnockback} ;</li>
 *   <li>combos (bonus progressif), crit (saut/chute), backstab, estoc perçant,
 *       sweep multi-cibles, disableShield ;</li>
 *   <li>particules + son serveur (vus/entendus par tous) ;</li>
 *   <li>payload S2C {@link MeleeHitPayload} → hitstop, shake, chiffres flottants.</li>
 * </ul>
 *
 * <p>Un garde ré-entrant ({@link #reentrant}) protège les appels internes à
 * {@code damage} (sweep) contre toute récursion via les events de dégâts.</p>
 */
public final class MeleeCombat {

    private MeleeCombat() {}

    /** garde ré-entrant : nos propres appels damage ne se ré-interceptent pas. */
    private static boolean reentrant = false;

    /** état de combo par joueur (compteur + horodatage du dernier coup). */
    private static final class Combo { int count; long lastHitTick; }
    private static final Map<UUID, Combo> COMBOS = new HashMap<>();

    private static final long COMBO_WINDOW_TICKS = 60;   // 3 s pour enchaîner
    private static final int COMBO_CAP = 8;               // plafond du bonus

    public static void init() {
        AttackEntityCallback.EVENT.register((player, world, hand, target, hit) -> {
            // on ne gère QUE nos armes ; sinon comportement vanilla intact
            if (!(player.getMainHandStack().getItem() instanceof HarborWeapon weapon)) {
                return ActionResult.PASS;
            }
            // logique serveur uniquement ; on annule le coup vanilla des deux côtés
            if (world.isClient || !(world instanceof ServerWorld sw)
                    || !(player instanceof ServerPlayerEntity attacker)
                    || !(target instanceof LivingEntity victim)) {
                return ActionResult.FAIL;
            }
            if (reentrant) return ActionResult.FAIL;
            strike(sw, attacker, victim, weapon);
            return ActionResult.FAIL;
        });
    }

    /** Traite un coup complet sur la cible principale (+ sweep éventuel). */
    private static void strike(ServerWorld world, ServerPlayerEntity attacker,
                               LivingEntity victim, HarborWeapon weapon) {
        long tick = world.getTime();

        // ── combo : incrémente si dans la fenêtre, sinon repart à 1 ──────
        Combo combo = COMBOS.computeIfAbsent(attacker.getUuid(), k -> new Combo());
        combo.count = (tick - combo.lastHitTick <= COMBO_WINDOW_TICKS) ? combo.count + 1 : 1;
        combo.lastHitTick = tick;
        int comboLevel = Math.min(combo.count, COMBO_CAP);

        // ── dégâts de base = attribut d'attaque (arme + force + …) ──────
        double base = attacker.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE);

        // crit vanilla-like : en chute, pas au sol, pas dans un liquide, pas en sprint
        boolean crit = attacker.fallDistance > 0.0f && !attacker.isOnGround()
                && !attacker.isClimbing() && !attacker.isTouchingWater()
                && !attacker.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.BLINDNESS)
                && !attacker.hasVehicle() && !attacker.isSprinting();

        // backstab : la cible tourne le dos à l'attaquant (produit scalaire)
        boolean backstab = weapon.backstabMult() > 0f && isBehind(attacker, victim);

        double dmg = base;
        if (comboLevel > 1) dmg += weapon.comboStep() * (comboLevel - 1);   // combo
        dmg += weapon.pierceBonus();                                        // estoc perçant
        if (crit) dmg *= weapon.critMult();                                 // crit
        if (backstab) dmg *= weapon.backstabMult();                         // backstab

        float dealt = applyDamage(world, attacker, victim, weapon, (float) dmg);
        if (dealt <= 0f) { /* coup bloqué/invulnérable : pas de feedback plein */ }

        // ── disableShield (battleaxe) ───────────────────────────────────
        if (weapon.disableShield() && victim instanceof PlayerEntity pv && pv.isBlocking()) {
            pv.disableShield();
        }

        // ── knockback fort & fiable façon 1.7 (dir attaquant → cible) ────
        double dx = victim.getX() - attacker.getX();
        double dz = victim.getZ() - attacker.getZ();
        victim.takeKnockback(weapon.knockback(), -dx, -dz);

        // ── FX serveur : particules + son (tout le monde voit/entend) ────
        spawnHitFx(world, victim, crit, weapon.heavy());
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                crit ? SoundEvents.ENTITY_PLAYER_ATTACK_CRIT : weapon.hitSound(),
                SoundCategory.PLAYERS, 1.0f,
                0.95f + world.random.nextFloat() * 0.1f);

        // ── payload feel client (attaquant : hitstop/shake ; chiffre flottant) ──
        sendHit(attacker, victim, dealt, crit, weapon.heavy(), comboLevel);

        // ── sweep léger multi-cibles (longsword) ────────────────────────
        if (weapon.sweep()) doSweep(world, attacker, victim, weapon, (float) base);
    }

    /** Applique les dégâts avec le garde ré-entrant ; renvoie les dégâts subis. */
    private static float applyDamage(ServerWorld world, ServerPlayerEntity attacker,
                                     LivingEntity victim, HarborWeapon weapon, float amount) {
        float before = victim.getHealth();
        reentrant = true;
        try {
            victim.damage(world.getDamageSources().playerAttack(attacker), amount);
        } finally {
            reentrant = false;
        }
        // dégâts réellement infligés (pour le chiffre flottant ; ~amount sinon)
        float diff = before - victim.getHealth();
        return diff > 0f ? diff : (victim.hurtTime > 0 ? amount : 0f);
    }

    /** Balaie les cibles autour du point d'impact (sweep léger longsword). */
    private static void doSweep(ServerWorld world, ServerPlayerEntity attacker,
                                LivingEntity mainTarget, HarborWeapon weapon, float base) {
        float r = weapon.sweepRange();
        Box box = mainTarget.getBoundingBox().expand(r, 0.4, r);
        float sweepDmg = Math.max(1f, base * 0.34f);   // le sweep touche fort mais < coup plein
        for (Entity e : world.getOtherEntities(attacker, box)) {
            if (e == mainTarget || !(e instanceof LivingEntity le) || !le.isAlive()) continue;
            if (attacker.squaredDistanceTo(e) > (r + 3f) * (r + 3f)) continue;
            reentrant = true;
            try {
                le.damage(world.getDamageSources().playerAttack(attacker), sweepDmg);
            } finally {
                reentrant = false;
            }
            double dx = le.getX() - attacker.getX();
            double dz = le.getZ() - attacker.getZ();
            le.takeKnockback(weapon.knockback() * 0.5f, -dx, -dz);
        }
        // particule de sweep au centre
        world.spawnParticles(ParticleTypes.SWEEP_ATTACK,
                mainTarget.getX(), mainTarget.getBodyY(0.5), mainTarget.getZ(),
                1, 0, 0, 0, 0);
    }

    /** La cible tourne-t-elle le dos à l'attaquant ? (backstab dague) */
    private static boolean isBehind(PlayerEntity attacker, LivingEntity victim) {
        Vec3d look = Vec3d.fromPolar(0, victim.getYaw()).normalize();          // regard cible (plan XZ)
        Vec3d toAtk = attacker.getPos().subtract(victim.getPos());
        toAtk = new Vec3d(toAtk.x, 0, toAtk.z);
        if (toAtk.lengthSquared() < 1e-4) return false;
        // attaquant DERRIÈRE la cible = il est dans le dos → dot(look, toAtk) < 0
        return look.dotProduct(toAtk.normalize()) < -0.2;
    }

    /** Particules d'impact (crit doré, sang générique, éclat renforcé si lourd). */
    private static void spawnHitFx(ServerWorld world, LivingEntity victim,
                                   boolean crit, boolean heavy) {
        double x = victim.getX(), y = victim.getBodyY(0.6), z = victim.getZ();
        int n = heavy ? 18 : 10;
        world.spawnParticles(ParticleTypes.DAMAGE_INDICATOR, x, y, z, n, 0.3, 0.3, 0.3, 0.12);
        if (crit) {
            world.spawnParticles(ParticleTypes.CRIT, x, y, z, heavy ? 24 : 14, 0.4, 0.4, 0.4, 0.35);
            world.spawnParticles(ParticleTypes.ENCHANTED_HIT, x, y, z, 8, 0.3, 0.3, 0.3, 0.2);
        }
        if (heavy) {
            world.spawnParticles(ParticleTypes.SWEEP_ATTACK, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    /** Envoie le payload de feel à l'attaquant (hitstop/shake + chiffre flottant). */
    private static void sendHit(ServerPlayerEntity attacker, LivingEntity victim,
                                float dealt, boolean crit, boolean heavy, int combo) {
        float shown = Math.max(0.5f, MathHelper.floor(dealt * 10f) / 10f);
        ServerPlayNetworking.send(attacker,
                new MeleeHitPayload(victim.getId(), shown, crit, heavy, combo));
    }

    // ═══════════════════════════════════════════════════════════════════
    //  API pour les CAPACITÉS d'arme (clic droit) — réutilise tout le feel.
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Applique un coup de CAPACITÉ à une cible : dégâts (garde ré-entrant),
     * knockback dirigé attaquant→cible (radial quand l'attaquant est le centre),
     * particules d'impact, son de l'arme et payload de feel (hitstop/shake +
     * chiffre flottant). Réutilisé par toutes les capacités {@link WeaponAbilities}.
     *
     * @return dégâts réellement infligés (0 si bloqué/invulnérable).
     */
    public static float abilityHit(ServerWorld world, ServerPlayerEntity attacker,
                                   LivingEntity victim, HarborWeapon weapon,
                                   float damage, float knockback, boolean crit) {
        float dealt = applyDamage(world, attacker, victim, weapon, damage);
        double dx = victim.getX() - attacker.getX();
        double dz = victim.getZ() - attacker.getZ();
        victim.takeKnockback(knockback, -dx, -dz);
        spawnHitFx(world, victim, crit, weapon.heavy());
        world.playSound(null, victim.getX(), victim.getY(), victim.getZ(),
                weapon.hitSound(), SoundCategory.PLAYERS, 1.0f,
                0.95f + world.random.nextFloat() * 0.1f);
        sendHit(attacker, victim, dealt, crit, weapon.heavy(), 0);
        return dealt;
    }

    /**
     * Déclenche UNIQUEMENT le feel client (hitstop + shake) sans cible : sert au
     * ressenti d'une capacité qui ne touche personne (dash à vide, onde ratée…).
     * On envoie un {@link MeleeHitPayload} avec {@code victimId = -1} : côté client
     * {@code MeleeDamageFx.add} ignore l'entité introuvable, seul le shake joue.
     */
    public static void sendShake(ServerPlayerEntity attacker, boolean heavy) {
        ServerPlayNetworking.send(attacker,
                new MeleeHitPayload(-1, 0f, false, heavy, 0));
    }
}
