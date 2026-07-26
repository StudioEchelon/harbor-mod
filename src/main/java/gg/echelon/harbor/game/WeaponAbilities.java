package gg.echelon.harbor.game;

import gg.echelon.harbor.game.HarborWeapons.HarborWeapon;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * LES 5 CAPACITÉS UNIQUES (clic droit) des armes Harbor.
 *
 * <p>Chaque arme a une identité de capacité distincte, appelée depuis
 * {@code HarborWeapons.<Arme>Item#use}. Toutes réutilisent
 * {@link MeleeCombat#abilityHit} (dégâts + knockback + particules + son + payload
 * de feel) et {@link MeleeCombat#sendShake} (ressenti à vide), donc pas de
 * double-dégât ni de désync. Le cooldown par arme est posé côté appelant via
 * l'{@code ItemCooldownManager} (visible sur l'icône).</p>
 *
 * <ul>
 *   <li>LONGSWORD → {@link #whirlwind} : tourbillon AoE 360° + knockback radial.</li>
 *   <li>RAPIER → {@link #lunge} : fente/dash avant + estoc perçant qui traverse.</li>
 *   <li>DAGGER → {@link #throwDagger} : lancer (hitscan) rapide avec traînée.</li>
 *   <li>BATTLEAXE → {@link #slam} : frappe au sol → onde de choc + brise-bouclier.</li>
 *   <li>LANCE → {@link #charge} : ruée avant qui transperce la 1re cible.</li>
 * </ul>
 */
public final class WeaponAbilities {

    private WeaponAbilities() {}

    /** dégâts d'attaque courants du joueur (arme + force + …). */
    private static float baseDamage(ServerPlayerEntity p) {
        return (float) p.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE);
    }

    // ─────────────────────────────────────────────────────────────────
    // LONGSWORD — TOURBILLON : balaie tout autour à 360°, knockback radial.
    // ─────────────────────────────────────────────────────────────────
    public static void whirlwind(ServerWorld w, ServerPlayerEntity p, HarborWeapon weapon) {
        float radius = 3.0f;
        float dmg = baseDamage(p) * 0.8f;   // un peu moins qu'un coup plein, mais multi-cibles
        Box box = p.getBoundingBox().expand(radius, 1.0, radius);
        int touched = 0;
        for (Entity e : w.getOtherEntities(p, box)) {
            if (!(e instanceof LivingEntity le) || !le.isAlive()) continue;
            if (p.squaredDistanceTo(e) > radius * radius) continue;
            // knockback radial fort (dir attaquant→cible = vers l'extérieur)
            MeleeCombat.abilityHit(w, p, le, weapon, dmg, 1.1f, false);
            touched++;
        }
        // anneau de particules de sweep sur 360°
        double cx = p.getX(), cy = p.getBodyY(0.5), cz = p.getZ();
        for (int i = 0; i < 36; i++) {
            double a = i * Math.PI / 18.0;
            double px = cx + Math.cos(a) * radius, pz = cz + Math.sin(a) * radius;
            w.spawnParticles(ParticleTypes.SWEEP_ATTACK, px, cy, pz, 1, 0, 0, 0, 0);
            w.spawnParticles(ParticleTypes.CRIT, px, cy, pz, 1, 0, 0.1, 0, 0.02);
        }
        w.playSound(null, cx, cy, cz, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP,
                SoundCategory.PLAYERS, 1.2f, 0.8f);
        MeleeCombat.sendShake(p, touched > 0);
    }

    // ─────────────────────────────────────────────────────────────────
    // RAPIER — FENTE/DASH : bond avant + estoc perçant qui traverse la ligne.
    // ─────────────────────────────────────────────────────────────────
    public static void lunge(ServerWorld w, ServerPlayerEntity p, HarborWeapon weapon) {
        Vec3d dir = p.getRotationVec(1f);
        // dash avant (~4 blocs) : petite montée pour ne pas coller au sol
        p.addVelocity(dir.x * 1.6, 0.18, dir.z * 1.6);
        p.velocityModified = true;

        double reach = 4.5;
        Vec3d start = p.getEyePos();
        Vec3d end = start.add(dir.multiply(reach));
        float dmg = baseDamage(p) + 4.0f;   // estoc perçant : dégâts renforcés
        Box scan = p.getBoundingBox().stretch(dir.multiply(reach)).expand(0.8);
        int hits = 0;
        for (Entity e : w.getOtherEntities(p, scan)) {
            if (!(e instanceof LivingEntity le) || !le.isAlive()) continue;
            if (e.getBoundingBox().expand(0.35).raycast(start, end).isEmpty()) continue;
            // traverse : on touche TOUTES les cibles alignées, faible knockback
            MeleeCombat.abilityHit(w, p, le, weapon, dmg, 0.25f, false);
            hits++;
        }
        // traînée d'estoc le long de la ligne
        for (double d = 0.6; d < reach; d += 0.4) {
            Vec3d pp = start.add(dir.multiply(d));
            w.spawnParticles(ParticleTypes.CRIT, pp.x, pp.y, pp.z, 1, 0.02, 0.02, 0.02, 0.0);
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ENTITY_PLAYER_ATTACK_STRONG,
                SoundCategory.PLAYERS, 1.0f, 1.5f);
        MeleeCombat.sendShake(p, false);
    }

    // ─────────────────────────────────────────────────────────────────
    // DAGGER — LANCER : projectile hitscan rapide (le plus robuste, sans entité).
    // ─────────────────────────────────────────────────────────────────
    public static void throwDagger(ServerWorld w, ServerPlayerEntity p, HarborWeapon weapon) {
        double range = 14.0;
        Vec3d start = p.getEyePos();
        Vec3d dir = p.getRotationVec(1f);
        Vec3d end = start.add(dir.multiply(range));
        LivingEntity target = null;
        double best = range;
        Box scan = p.getBoundingBox().stretch(dir.multiply(range)).expand(1.0);
        for (Entity e : w.getOtherEntities(p, scan,
                en -> en instanceof LivingEntity && en.isAlive())) {
            var hit = e.getBoundingBox().expand(0.3).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) { best = d; target = (LivingEntity) e; }
            }
        }
        // traînée de la dague lancée
        for (double d = 0.8; d < best; d += 0.5) {
            Vec3d pp = start.add(dir.multiply(d));
            w.spawnParticles(ParticleTypes.CRIT, pp.x, pp.y, pp.z, 1, 0, 0, 0, 0.0);
        }
        if (target != null) {
            float dmg = baseDamage(p) * 0.9f;
            MeleeCombat.abilityHit(w, p, target, weapon, dmg, 0.3f, false);
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ITEM_TRIDENT_THROW,
                SoundCategory.PLAYERS, 0.9f, 1.6f);
        MeleeCombat.sendShake(p, false);   // léger/rapide
    }

    // ─────────────────────────────────────────────────────────────────
    // BATTLEAXE — FRAPPE AU SOL : onde de choc AoE + gros KB + brise-bouclier.
    // ─────────────────────────────────────────────────────────────────
    public static void slam(ServerWorld w, ServerPlayerEntity p, HarborWeapon weapon) {
        // télégraphe court : petite bouffée de particules au-dessus de l'arme
        w.spawnParticles(ParticleTypes.ENCHANTED_HIT,
                p.getX(), p.getBodyY(1.2), p.getZ(), 6, 0.3, 0.2, 0.3, 0.02);
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ITEM_TRIDENT_RIPTIDE_1,
                SoundCategory.PLAYERS, 0.7f, 0.6f);

        float radius = 3.5f;
        float dmg = baseDamage(p) * 0.9f;
        Box box = p.getBoundingBox().expand(radius, 1.5, radius);
        for (Entity e : w.getOtherEntities(p, box)) {
            if (!(e instanceof LivingEntity le) || !le.isAlive()) continue;
            if (p.squaredDistanceTo(e) > radius * radius) continue;
            MeleeCombat.abilityHit(w, p, le, weapon, dmg, 1.9f, true);
            // brise-bouclier de l'onde de choc
            if (le instanceof PlayerEntity pv && pv.isBlocking()) pv.disableShield();
            // projection verticale (soulève la cible)
            le.addVelocity(0, 0.45, 0);
            le.velocityModified = true;
        }
        // onde de choc au sol
        double cx = p.getX(), cy = p.getY(), cz = p.getZ();
        w.spawnParticles(ParticleTypes.EXPLOSION, cx, cy + 0.2, cz, 1, 0, 0, 0, 0);
        for (int i = 0; i < 40; i++) {
            double a = i * Math.PI / 20.0;
            w.spawnParticles(ParticleTypes.SWEEP_ATTACK,
                    cx + Math.cos(a) * radius * 0.8, cy + 0.2, cz + Math.sin(a) * radius * 0.8,
                    1, 0, 0, 0, 0);
        }
        w.playSound(null, cx, cy, cz, SoundEvents.ENTITY_GENERIC_EXPLODE,
                SoundCategory.PLAYERS, 0.9f, 0.7f);
        w.playSound(null, cx, cy, cz, SoundEvents.ENTITY_PLAYER_ATTACK_CRIT,
                SoundCategory.PLAYERS, 1.0f, 0.6f);
        MeleeCombat.sendShake(p, true);   // arme lourde : shake/hitstop marqués
    }

    // ─────────────────────────────────────────────────────────────────
    // LANCE — CHARGE : ruée avant, transperce la 1re cible, dégâts selon élan.
    // ─────────────────────────────────────────────────────────────────
    public static void charge(ServerWorld w, ServerPlayerEntity p, HarborWeapon weapon) {
        Vec3d dir = p.getRotationVec(1f);
        // ruée puissante vers l'avant
        p.addVelocity(dir.x * 1.9, 0.2, dir.z * 1.9);
        p.velocityModified = true;

        double reach = 5.0;
        Vec3d start = p.getEyePos();
        Vec3d end = start.add(dir.multiply(reach));
        LivingEntity first = null;
        double dist = reach;
        Box scan = p.getBoundingBox().stretch(dir.multiply(reach)).expand(1.0);
        for (Entity e : w.getOtherEntities(p, scan,
                en -> en instanceof LivingEntity && en.isAlive())) {
            var hit = e.getBoundingBox().expand(0.4).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < dist) { dist = d; first = (LivingEntity) e; }
            }
        }
        if (first != null) {
            // dégâts selon la distance de charge : plus la cible est loin, plus l'élan est fort
            float elan = MathHelper.clamp((float) (dist / reach), 0.4f, 1.0f);
            float dmg = baseDamage(p) * (1.0f + elan);
            MeleeCombat.abilityHit(w, p, first, weapon, dmg, 1.0f, false);
        }
        // traînée de la ruée
        for (double d = 0.6; d < reach; d += 0.5) {
            Vec3d pp = start.add(dir.multiply(d));
            w.spawnParticles(ParticleTypes.SWEEP_ATTACK, pp.x, pp.y, pp.z, 1, 0, 0, 0, 0);
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ITEM_TRIDENT_RIPTIDE_2,
                SoundCategory.PLAYERS, 1.0f, 1.0f);
        MeleeCombat.sendShake(p, false);
    }
}
