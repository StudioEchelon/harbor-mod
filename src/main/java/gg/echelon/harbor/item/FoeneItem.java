package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.passive.FishEntity;
import net.minecraft.entity.passive.SquidEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.function.Predicate;

/**
 * HARPON-FOËNE — item PÊCHEUR niveau 10. La fourche du pêcheur au petit
 * trident : clic droit sur un poisson (≤ 12 blocs) → coup de foëne à distance,
 * le poisson est embroché et son butin est RAMENÉ vers le pêcheur (les drops
 * volent vers lui). 12 XP pêcheur par poisson. Ne touche que la vie marine
 * pêchable (poissons + calamars) — pas une arme.
 */
public class FoeneItem extends Item implements JobGatedItem {

    private static final double RANGE = 12.0;

    public FoeneItem(Settings settings) { super(settings); }

    @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }
    @Override public int reqLevel() { return 10; }

    private static boolean spearable(Entity e) {
        return e.isAlive() && (e instanceof FishEntity || e instanceof SquidEntity
                || e instanceof gg.echelon.harbor.entity.LanternfishEntity
                || e instanceof gg.echelon.harbor.entity.AbyssAnglerEntity
                || e instanceof gg.echelon.harbor.entity.MuncherFishEntity);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);
        if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(stack);
        if (!(world instanceof ServerWorld sw) || !(user instanceof ServerPlayerEntity pl)) {
            return TypedActionResult.pass(stack);
        }

        Vec3d start = pl.getEyePos();
        Vec3d dir = pl.getRotationVec(1f);
        Vec3d end = start.add(dir.multiply(RANGE));
        Predicate<Entity> target = FoeneItem::spearable;
        EntityHitResult hit = ProjectileUtil.raycast(pl, start, end,
                pl.getBoundingBox().stretch(dir.multiply(RANGE)).expand(1.0), target, RANGE * RANGE);

        pl.getItemCooldownManager().set(this, 30);
        if (hit == null || !(hit.getEntity() instanceof LivingEntity fish)) {
            world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP,
                    SoundCategory.PLAYERS, 0.7f, 1.3f);
            return TypedActionResult.success(stack);
        }

        // trait de bulles jusqu'à la cible, coup fatal, drops aspirés vers le pêcheur
        Vec3d at = fish.getPos();
        for (double d = 1; d < start.distanceTo(at); d += 0.8) {
            Vec3d p = start.add(dir.multiply(d));
            sw.spawnParticles(ParticleTypes.BUBBLE_POP, p.x, p.y, p.z, 1, 0.02, 0.02, 0.02, 0.0);
        }
        fish.damage(pl.getDamageSources().playerAttack(pl), 30f);
        sw.playSound(null, fish.getBlockPos(), SoundEvents.ITEM_TRIDENT_HIT,
                SoundCategory.PLAYERS, 0.9f, 1.2f);
        for (ItemEntity drop : sw.getEntitiesByClass(ItemEntity.class,
                new Box(at, at).expand(2.5), e -> true)) {
            Vec3d pull = pl.getPos().add(0, 0.5, 0).subtract(drop.getPos()).normalize().multiply(0.75);
            drop.setVelocity(pull);
        }
        Jobs.onFoeneCatch(pl);
        stack.damage(1, pl, hand == Hand.OFF_HAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);
        return TypedActionResult.success(stack);
    }
}
