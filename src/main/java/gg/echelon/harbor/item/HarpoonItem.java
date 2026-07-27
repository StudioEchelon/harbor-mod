package gg.echelon.harbor.item;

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

        // sneak + clic : on décroche le poisson
        if (!fish.isEmpty() && user.isSneaking()) {
            user.giveItemStack(new ItemStack(itemFor(fish)));
            NbtCompound nbt = data.copyNbt();
            nbt.remove("fish");
            stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
            world.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_ITEM_PICKUP,
                    SoundCategory.PLAYERS, 0.8f, 1.1f);
            return TypedActionResult.success(stack);
        }

        if (!fish.isEmpty()) {
            user.sendMessage(Text.literal("§7Le harpon est déjà chargé — §fsneak + clic§7 pour récupérer."), true);
            return TypedActionResult.pass(stack);
        }

        // débris flottant en vue → on le TIRE vers soi (grappin)
        {
            Vec3d s2 = user.getEyePos();
            Vec3d d2 = user.getRotationVec(1f);
            Vec3d e2 = s2.add(d2.multiply(grabRange));
            gg.echelon.harbor.entity.DriftEntity bestDrift = null;
            double bd = grabRange;
            for (Entity en : world.getOtherEntities(user, user.getBoundingBox().stretch(d2.multiply(grabRange)).expand(1.5),
                    x2 -> x2 instanceof gg.echelon.harbor.entity.DriftEntity)) {
                var hit = en.getBoundingBox().expand(0.6).raycast(s2, e2);
                if (hit.isPresent()) {
                    double dd = s2.distanceTo(hit.get());
                    if (dd < bd) { bd = dd; bestDrift = (gg.echelon.harbor.entity.DriftEntity) en; }
                }
            }
            if (bestDrift != null) {
                bestDrift.hook(user);   // traction continue + ramassage à l'arrivée (FirstCatch inclus)
                world.playSound(null, user.getBlockPos(), SoundEvents.ITEM_TRIDENT_RETURN,
                        SoundCategory.PLAYERS, 0.9f, 1.1f);
                user.getItemCooldownManager().set(this, 10);
                user.sendMessage(Text.literal("§b⚓ Ramené !"), true);
                return TypedActionResult.success(stack);
            }
        }

        // visée : premier poisson à portée
        Vec3d start = user.getEyePos();
        Vec3d dir = user.getRotationVec(1f);
        Vec3d end = start.add(dir.multiply(range));
        FishEntity target = null;
        double best = range;
        for (Entity e : world.getOtherEntities(user, user.getBoundingBox().stretch(dir.multiply(range)).expand(1.5),
                en -> en instanceof FishEntity && en.isAlive())) {
            var hit = e.getBoundingBox().expand(gun ? 0.6 : 0.4).raycast(start, end);
            if (hit.isPresent()) {
                double d = start.distanceTo(hit.get());
                if (d < best) { best = d; target = (FishEntity) e; }
            }
        }
        if (target == null) {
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

        NbtCompound nbt = data != null ? data.copyNbt() : new NbtCompound();
        nbt.putString("fish", idFor(target.getType()));
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        ((ServerWorld) world).spawnParticles(ParticleTypes.SPLASH,
                target.getX(), target.getY() + 0.3, target.getZ(), 16, 0.3, 0.3, 0.3, 0.1);
        ((ServerWorld) world).spawnParticles(ParticleTypes.BUBBLE_POP,
                target.getX(), target.getY() + 0.3, target.getZ(), 8, 0.2, 0.2, 0.2, 0.05);
        world.playSound(null, target.getBlockPos(), SoundEvents.ITEM_TRIDENT_HIT,
                SoundCategory.PLAYERS, 0.9f, 1.2f);
        target.discard();
        user.getItemCooldownManager().set(this, cooldown);
        user.sendMessage(Text.literal("§b🐟 Attrapé ! §7(sneak + clic pour le récupérer)"), true);
        return TypedActionResult.success(stack);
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
