package gg.echelon.harbor.item;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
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
 * BOUÉE : on la lance à un équipier à l'eau (jusqu'à 24 blocs, visée souple).
 * La cible est tirée vers toi et respire un moment. 5 s de recharge.
 */
public class LifebuoyItem extends Item {

    public LifebuoyItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);

        Vec3d eye = user.getEyePos(), look = user.getRotationVec(1f);
        LivingEntity best = null;
        double bestDot = 0.94;   // visée large : c'est un sauvetage, pas un sniper
        for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class,
                user.getBoundingBox().expand(24), x -> x != user && x.isTouchingWater())) {
            Vec3d to = e.getPos().add(0, 0.5, 0).subtract(eye);
            if (to.length() > 24) continue;
            double dot = to.normalize().dotProduct(look);
            if (dot > bestDot) { bestDot = dot; best = e; }
        }
        if (best == null) {
            user.sendMessage(Text.literal("§7Vise quelqu'un à l'eau pour lancer la bouée."), true);
            return TypedActionResult.pass(stack);
        }

        // la corde se tend : la cible file vers le lanceur
        Vec3d pull = eye.subtract(best.getPos()).normalize().multiply(1.4).add(0, 0.45, 0);
        best.setVelocity(pull);
        best.velocityDirty = true;
        best.addStatusEffect(new StatusEffectInstance(StatusEffects.WATER_BREATHING, 200, 0, false, true));
        best.addStatusEffect(new StatusEffectInstance(StatusEffects.REGENERATION, 80, 0, false, true));

        ServerWorld sw = (ServerWorld) world;
        Vec3d mid = eye.add(best.getPos().subtract(eye).multiply(0.5));
        sw.spawnParticles(ParticleTypes.SPLASH, best.getX(), best.getY() + 0.5, best.getZ(), 20, 0.6, 0.3, 0.6, 0.1);
        sw.spawnParticles(ParticleTypes.BUBBLE_POP, mid.x, mid.y, mid.z, 10, 1.2, 0.4, 1.2, 0.02);
        world.playSound(null, user.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 1f, 0.8f);
        user.getItemCooldownManager().set(this, 100);
        return TypedActionResult.success(stack);
    }
}
