package gg.echelon.harbor.item;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.List;

/**
 * PISTOLETS À MUNITION SPÉCIALE — même schéma de contrôle que
 * {@link PirateGunItem} (clic gauche = viser, clic droit = tirer, R = recharger,
 * chargeur + munitions d'inventaire), mais le PROJECTILE change tout :
 *
 * <ul>
 *   <li>{@link Kind#LEAD} — plombs standard : on laisse tourner le tir du parent.</li>
 *   <li>{@link Kind#HARPOON} — harpon court : courte portée, et la cible est
 *       <b>tirée vers le tireur</b> (câble de particules + traction).</li>
 *   <li>{@link Kind#VENOM} — fléchette empoisonnée : dégâts d'impact ridicules,
 *       mais Poison II 8 s + Faiblesse 6 s.</li>
 *   <li>{@link Kind#INCENDIARY} — balle incendiaire : la cible s'embrase 7 s et
 *       le point d'impact crache une gerbe de flammes (aucun bloc allumé : pas
 *       de grief).</li>
 * </ul>
 *
 * <p>Le NBT du chargeur réutilise les MÊMES clés {@code CUSTOM_DATA} que le
 * parent ({@code ammo}, {@code reload_until}) — les helpers du parent sont
 * privés, on les redéclare comme le fait déjà {@link NetShotgunItem}. Résultat :
 * HUD, tooltip, recharge et visée client marchent sans une ligne de client.</p>
 */
public class HarborPistolItem extends PirateGunItem {

    public enum Kind { LEAD, HARPOON, VENOM, INCENDIARY }

    private final Kind kind;

    public HarborPistolItem(Settings settings, Kind kind, float spreadDeg, double range,
                            float damage, int cooldown, float recoil, int magSize, int reloadTicks) {
        super(settings, 1, spreadDeg, range, damage, cooldown, recoil, false, magSize, reloadTicks);
        this.kind = kind;
    }

    public Kind kind() { return kind; }

    private static NbtCompound nbt(ItemStack stack) {
        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        return data != null ? data.copyNbt() : new NbtCompound();
    }

    private static void saveNbt(ItemStack stack, NbtCompound n) {
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
    }

    private String ammoBar(int ammo) {
        return "§6" + "▮".repeat(Math.max(0, ammo))
                + "§8" + "▯".repeat(Math.max(0, magSize() - ammo));
    }

    @Override
    public void fire(ServerWorld sw, PlayerEntity user, boolean ads) {
        if (kind == Kind.LEAD) {   // plombs standard : le tir du parent, tel quel
            super.fire(sw, user, ads);
            return;
        }
        if (user.getItemCooldownManager().isCoolingDown(this)) return;

        ItemStack stack = user.getMainHandStack();
        NbtCompound n = nbt(stack);
        if (n.getLong("reload_until") > sw.getTime()) return;   // en pleine recharge

        int ammo = n.contains("ammo") ? n.getInt("ammo") : 0;
        if (ammo <= 0) {
            sw.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_DISPENSER_FAIL,
                    SoundCategory.PLAYERS, 0.8f, 1.3f);
            user.sendMessage(Text.literal("§c✕ Vide — R pour recharger"), true);
            user.getItemCooldownManager().set(this, 8);
            return;
        }
        n.putInt("ammo", ammo - 1);
        saveNbt(stack, n);
        user.sendMessage(Text.literal(ammoBar(ammo - 1)), true);
        user.getItemCooldownManager().set(this, cooldownTicks());

        Vec3d start = user.getEyePos();
        Vec3d look = user.getRotationVec(1f);
        float spread = ads ? spreadDeg() * adsSpreadFactor() : spreadDeg();
        Vec3d dir = look;
        if (spread > 0) {
            double s = Math.toRadians(spread);
            dir = look.add((sw.random.nextDouble() - 0.5) * s * 2,
                    (sw.random.nextDouble() - 0.5) * s * 2,
                    (sw.random.nextDouble() - 0.5) * s * 2).normalize();
        }

        // départ du coup : flash + son propre à la munition
        Vec3d muzzle = start.add(look.multiply(1.1)).add(0, -0.15, 0);
        sw.spawnParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 3, 0.05, 0.05, 0.05, 0.02);
        sw.spawnParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 5, 0.1, 0.1, 0.1, 0.02);
        sw.playSound(null, user.getBlockPos(), switch (kind) {
            case HARPOON -> SoundEvents.ITEM_CROSSBOW_SHOOT;
            case VENOM -> SoundEvents.ENTITY_BLAZE_SHOOT;
            default -> SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST;
        }, SoundCategory.PLAYERS, 0.9f, kind == Kind.VENOM ? 1.6f : 1.1f);

        // portée coupée par les blocs
        double dist = range();
        var bhit = sw.raycast(new RaycastContext(start, start.add(dir.multiply(range())),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, user));
        if (bhit.getType() != HitResult.Type.MISS) dist = start.distanceTo(bhit.getPos());
        Vec3d end = start.add(dir.multiply(dist));

        LivingEntity target = null;
        double best = dist;
        for (Entity e : sw.getOtherEntities(user,
                user.getBoundingBox().stretch(dir.multiply(dist)).expand(1.2),
                en -> en instanceof LivingEntity le && le.isAlive())) {
            var hit = e.getBoundingBox().expand(0.25).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) { best = d; target = (LivingEntity) e; }
            }
        }

        // traînée visible du projectile spécial
        Vec3d to = target != null ? target.getPos().add(0, target.getHeight() * 0.5, 0) : end;
        double flight = start.distanceTo(to);
        for (double d = 1.0; d < flight; d += 0.7) {
            Vec3d p = start.add(dir.multiply(d));
            sw.spawnParticles(switch (kind) {
                case HARPOON -> ParticleTypes.CRIT;
                case VENOM -> ParticleTypes.ITEM_SLIME;
                default -> ParticleTypes.FLAME;
            }, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
        }

        if (target != null) {
            target.timeUntilRegen = 0;
            target.damage(sw.getDamageSources().playerAttack(user), damage());
            applyEffect(sw, user, target, dir);
        } else {
            sw.spawnParticles(ParticleTypes.POOF, end.x, end.y, end.z, 3, 0.1, 0.1, 0.1, 0.02);
            if (kind == Kind.INCENDIARY) {
                sw.spawnParticles(ParticleTypes.LAVA, end.x, end.y, end.z, 4, 0.1, 0.1, 0.1, 0.01);
            }
        }

        user.addVelocity(-look.x * 0.10, 0.05, -look.z * 0.10);
        user.velocityModified = true;
    }

    /** l'effet propre à la munition, appliqué sur la cible touchée. */
    private void applyEffect(ServerWorld sw, PlayerEntity user, LivingEntity target, Vec3d dir) {
        switch (kind) {
            case HARPOON -> {
                Vec3d pull = user.getPos().subtract(target.getPos());
                if (pull.lengthSquared() > 1e-4) {
                    pull = pull.normalize().multiply(0.85);
                    target.addVelocity(pull.x, 0.22, pull.z);
                    target.velocityModified = true;
                }
                sw.playSound(null, target.getBlockPos(), SoundEvents.ITEM_TRIDENT_RETURN,
                        SoundCategory.PLAYERS, 0.8f, 1.4f);
                sw.spawnParticles(ParticleTypes.CRIT, target.getX(), target.getBodyY(0.6), target.getZ(),
                        10, 0.2, 0.2, 0.2, 0.1);
            }
            case VENOM -> {
                target.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 160, 1));
                target.addStatusEffect(new StatusEffectInstance(StatusEffects.WEAKNESS, 120, 0));
                sw.spawnParticles(ParticleTypes.ITEM_SLIME, target.getX(), target.getBodyY(0.7),
                        target.getZ(), 14, 0.25, 0.3, 0.25, 0.05);
            }
            case INCENDIARY -> {
                target.setOnFireFor(7);
                sw.spawnParticles(ParticleTypes.FLAME, target.getX(), target.getBodyY(0.5),
                        target.getZ(), 20, 0.3, 0.4, 0.3, 0.03);
                sw.playSound(null, target.getBlockPos(), SoundEvents.ITEM_FIRECHARGE_USE,
                        SoundCategory.PLAYERS, 0.9f, 1.1f);
            }
            case LEAD -> { /* jamais atteint : le parent gère */ }
        }
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext ctx, List<Text> tooltip, TooltipType type) {
        switch (kind) {
            case LEAD -> tooltip.add(Text.literal("🔩 Plombs standard · fiable, précis")
                    .formatted(Formatting.GRAY));
            case HARPOON -> tooltip.add(Text.literal("🪝 Harpon court : tire la cible vers toi")
                    .formatted(Formatting.AQUA));
            case VENOM -> tooltip.add(Text.literal("☠ Fléchette : Poison II 8 s + Faiblesse 6 s")
                    .formatted(Formatting.GREEN));
            case INCENDIARY -> tooltip.add(Text.literal("🔥 Balle incendiaire : embrase 7 s")
                    .formatted(Formatting.GOLD));
        }
        tooltip.add(Text.literal("Clic gauche viser · clic droit tirer · R recharger")
                .formatted(Formatting.DARK_GRAY));
    }
}
