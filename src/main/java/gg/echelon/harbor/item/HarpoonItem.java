package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Lab;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * Harpon : clic droit sur un poisson en vue → il finit embroché sur la pointe
 * (rendu client). Sneak + clic droit → on récupère le poisson en item.
 *
 * <p><b>ARMEMENT (laboratoire)</b> : les champs {@code range}/{@code cooldown}/
 * {@code grabRange} sont des VALEURS DE BASE — les valeurs effectives se lisent
 * par UUID via {@link gg.echelon.harbor.game.Lab} à chaque {@code use()}
 * (défauts neutres si jamais amélioré). Spécialisations : Main du plongeur /
 * Pointe de combat (harpon), Rafale du corsaire / Harpon lourd (fusil).</p>
 */
public class HarpoonItem extends Item {

    private final double range;
    private final int cooldown;
    private final boolean gun;
    /** portée de RÉCUPÉRATION des flottants (grappin) — distincte du harponnage
     *  de poisson : le harpon à main ramasse au corps à corps, le harpon-fusil
     *  va chercher 4× plus loin. */
    private final double grabRange;

    public HarpoonItem(Settings settings) { this(settings, 9, 15, false, 6.0); }

    public HarpoonItem(Settings settings, double range, int cooldown, boolean gun) {
        this(settings, range, cooldown, gun, gun ? 24.0 : 6.0);
    }

    /** portée de récupération DE BASE — le sélecteur client passe par
     *  LabClientState (portée améliorée du joueur local). */
    public double grabRange() { return grabRange; }

    /** vrai pour le harpon-fusil (LabClientState choisit sa table d'upgrade). */
    public boolean isGun() { return gun; }

    public HarpoonItem(Settings settings, double range, int cooldown, boolean gun, double grabRange) {
        super(settings);
        this.range = range;
        this.cooldown = cooldown;
        this.gun = gun;
        this.grabRange = grabRange;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);

        var data = stack.get(DataComponentTypes.CUSTOM_DATA);
        String fish = data != null ? data.copyNbt().getString("fish") : "";

        // ── ARMEMENT : valeurs effectives par joueur (défauts = base item) ──
        java.util.UUID uid = user.getUuid();
        double effRange = gun ? Lab.gunRange(uid) : Lab.handRange(uid);
        double effGrab = gun ? Lab.gunGrab(uid) : Lab.handGrab(uid);
        int handSpec = gun ? Lab.SPEC_NONE : Lab.handSpec(uid);
        int gunSpec = gun ? Lab.gunSpec(uid) : Lab.SPEC_NONE;

        // sneak + clic : on décroche le poisson
        if (!fish.isEmpty() && user.isSneaking()) {
            user.giveItemStack(new ItemStack(itemFor(fish)));
            // « Main du plongeur » : chaque poisson harponné en donne 2
            if (handSpec == Lab.SPEC_A) user.giveItemStack(new ItemStack(itemFor(fish)));
            NbtCompound nbt = data.copyNbt();
            nbt.remove("fish");
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
            world.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                    SoundCategory.PLAYERS, 0.8f, 1.1f);
            return TypedActionResult.success(stack);
        }

        // pointe chargée : bloque le tir — SAUF le fusil avec CHARGEUR (rang ≥ 1),
        // dont les prises de salve supplémentaires vont directement à l'inventaire.
        boolean tipLoaded = !fish.isEmpty();
        if (tipLoaded && !(gun && Lab.armRank(uid, Lab.A_MAG) > 0)) {
            user.sendMessage(Text.literal("§7Le harpon est déjà chargé — §fsneak + clic§7 pour récupérer."), true);
            return TypedActionResult.pass(stack);
        }

        // débris flottant en vue → on le TIRE vers soi (grappin)
        {
            Vec3d s2 = user.getEyePos();
            Vec3d d2 = user.getRotationVec(1f);
            Vec3d e2 = s2.add(d2.multiply(effGrab));
            gg.echelon.harbor.entity.DriftEntity bestDrift = null;
            double bd = effGrab;
            for (Entity en : world.getOtherEntities(user, user.getBoundingBox().stretch(d2.multiply(effGrab)).expand(1.5),
                    x2 -> x2 instanceof gg.echelon.harbor.entity.DriftEntity)) {
                var hit = en.getBoundingBox().expand(0.6).raycast(s2, e2);
                if (hit.isPresent()) {
                    double dd = s2.distanceTo(hit.get());
                    if (dd < bd) { bd = dd; bestDrift = (gg.echelon.harbor.entity.DriftEntity) en; }
                }
            }
            if (bestDrift != null) {
                // « Harpon lourd » : traction 25 % plus vite (flag porté par la corde)
                bestDrift.hook(user, gunSpec == Lab.SPEC_B);   // traction continue + ramassage à l'arrivée (FirstCatch inclus)
                world.playSound(null, user.getBlockPos(), SoundEvents.ITEM_TRIDENT_RETURN,
                        SoundCategory.PLAYERS, 0.9f, 1.1f);
                // « Main du plongeur » : récupération de flottants SANS cooldown
                if (handSpec != Lab.SPEC_A) user.getItemCooldownManager().set(this, 10);
                user.sendMessage(Text.literal("§b⚓ Ramené !"), true);
                return TypedActionResult.success(stack);
            }
        }

        // visée : premier poisson à portée — « Harpon lourd » garde aussi le
        // 2e poisson aligné (le raycast continue après la première touche).
        Vec3d start = user.getEyePos();
        Vec3d dir = user.getRotationVec(1f);
        Vec3d end = start.add(dir.multiply(effRange));
        FishEntity target = null, second = null;
        double best = effRange, secondBest = effRange;
        for (Entity e : world.getOtherEntities(user, user.getBoundingBox().stretch(dir.multiply(effRange)).expand(1.5),
                en -> en instanceof FishEntity && en.isAlive())) {
            var hit = e.getBoundingBox().expand(gun ? 0.6 : 0.4).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) {
                    second = target; secondBest = best;
                    target = (FishEntity) e; best = d;
                } else if (d < secondBest) {
                    second = (FishEntity) e; secondBest = d;
                }
            }
        }
        if (gunSpec != Lab.SPEC_B) second = null;   // l'embrochage double est la spé

        if (target == null) {
            // « Pointe de combat » : à défaut de poisson, le harpon à main pique
            // un MOB HOSTILE en vue — dégâts + forte lenteur 3 s.
            if (handSpec == Lab.SPEC_B && strikeHostile(world, user, start, dir, end, effRange)) {
                user.getItemCooldownManager().set(this, Lab.handCooldown(uid));
                return TypedActionResult.success(stack);
            }
            world.playSound(null, user.getBlockPos(), gun ? SoundEvents.ITEM_CROSSBOW_SHOOT
                    : SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.PLAYERS, 0.5f, 1.4f);
            return TypedActionResult.pass(stack);
        }

        // fusil-harpon : détonation + traînée de bulles le long du câble
        if (gun) {
            world.playSound(null, user.getBlockPos(), SoundEvents.ITEM_CROSSBOW_SHOOT,
                    SoundCategory.PLAYERS, 0.9f, 0.8f);
            double dist = start.distanceTo(target.getPos());
            for (double d = 1; d < dist; d += 0.8) {
                Vec3d pp = start.add(dir.multiply(d));
                ((ServerWorld) world).spawnParticles(ParticleTypes.BUBBLE_POP, pp.x, pp.y, pp.z, 1, 0.05, 0.05, 0.05, 0.01);
            }
        }

        // 1re prise : sur la pointe si elle est libre, sinon (salve) direct en poche
        if (!tipLoaded) {
            NbtCompound nbt = data != null ? data.copyNbt() : new NbtCompound();
            nbt.putString("fish", idFor(target.getType()));
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        } else {
            user.giveItemStack(new ItemStack(itemFor(idFor(target.getType()))));
        }
        catchFx(world, target);
        target.discard();
        if (user instanceof net.minecraft.server.network.ServerPlayerEntity spl)
            gg.echelon.harbor.game.Jobs.onHarpoonCatch(spl);   // XP pêcheur (prise actée ici)

        // « Harpon lourd » : le 2e poisson embroché arrive directement en poche
        if (second != null) {
            user.giveItemStack(new ItemStack(itemFor(idFor(second.getType()))));
            catchFx(world, second);
            second.discard();
            if (user instanceof net.minecraft.server.network.ServerPlayerEntity spl)
                gg.echelon.harbor.game.Jobs.onHarpoonCatch(spl);
        }

        // cooldown : harpon à main = AFFÛTAGE (15→6) ; fusil = sémantique de
        // salve du CHARGEUR (2 ticks entre les tirs, plein en fin de salve).
        int cd = gun ? Lab.gunRegisterShot(uid) : Lab.handCooldown(uid);
        if (cd > 0) user.getItemCooldownManager().set(this, cd);
        user.sendMessage(Text.literal(second != null
                ? "§b🐟 Double prise ! §7(sneak + clic pour récupérer la pointe)"
                : "§b🐟 Attrapé ! §7(sneak + clic pour le récupérer)"), true);
        return TypedActionResult.success(stack);
    }

    /** éclaboussures + son d'une prise (partagé simple/double). */
    private static void catchFx(World world, FishEntity target) {
        ((ServerWorld) world).spawnParticles(ParticleTypes.SPLASH,
                target.getX(), target.getY() + 0.3, target.getZ(), 16, 0.3, 0.3, 0.3, 0.1);
        ((ServerWorld) world).spawnParticles(ParticleTypes.BUBBLE_POP,
                target.getX(), target.getY() + 0.3, target.getZ(), 8, 0.2, 0.2, 0.2, 0.05);
        world.playSound(null, target.getBlockPos(), SoundEvents.ITEM_TRIDENT_HIT,
                SoundCategory.PLAYERS, 0.9f, 1.2f);
    }

    /** « Pointe de combat » : harponne le premier MOB HOSTILE en vue — dégâts
     *  + forte lenteur 3 s. Réutilise le même raycast que les poissons, ne les
     *  touche jamais (appelé seulement quand aucun poisson n'est visé). */
    private boolean strikeHostile(World world, PlayerEntity user, Vec3d start, Vec3d dir, Vec3d end, double range) {
        net.minecraft.entity.mob.HostileEntity target = null;
        double best = range;
        for (Entity e : world.getOtherEntities(user, user.getBoundingBox().stretch(dir.multiply(range)).expand(1.5),
                en -> en instanceof net.minecraft.entity.mob.HostileEntity && en.isAlive())) {
            var hit = e.getBoundingBox().expand(0.4).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) { best = d; target = (net.minecraft.entity.mob.HostileEntity) e; }
            }
        }
        if (target == null) return false;
        target.damage(world.getDamageSources().playerAttack(user), 7.0f);
        // forte lenteur : Lenteur IV pendant 3 s (60 ticks)
        target.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                net.minecraft.entity.effect.StatusEffects.SLOWNESS, 60, 3), user);
        ((ServerWorld) world).spawnParticles(ParticleTypes.CRIT,
                target.getX(), target.getY() + target.getHeight() * 0.5, target.getZ(),
                12, 0.3, 0.3, 0.3, 0.15);
        world.playSound(null, target.getBlockPos(), SoundEvents.ITEM_TRIDENT_HIT_GROUND,
                SoundCategory.PLAYERS, 0.9f, 0.9f);
        user.sendMessage(Text.literal("§c⚔ Harponné !"), true);
        return true;
    }

    private static String idFor(EntityType<?> t) {
        if (t == EntityType.SALMON) return "salmon";
        if (t == EntityType.TROPICAL_FISH) return "tropical";
        if (t == EntityType.PUFFERFISH) return "puffer";
        return "cod";
    }

    public static Item itemFor(String id) {
        return switch (id) {
            case "salmon" -> Items.SALMON;
            case "tropical" -> Items.TROPICAL_FISH;
            case "puffer" -> Items.PUFFERFISH;
            default -> Items.COD;
        };
    }
}
