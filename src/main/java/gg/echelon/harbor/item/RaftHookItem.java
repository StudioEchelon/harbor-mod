package gg.echelon.harbor.item;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.HookProjectileEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.UseAction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * HOOK DE RAFT façon Raft : on CHARGE (clic droit maintenu) puis on LÂCHE pour
 * LANCER un vrai crochet ({@link HookProjectileEntity}) relié par une corde.
 * Le projectile vole avec gravité, se plante (bloc / entité / eau), hale les
 * caisses et objets flottants autour de lui pendant un instant, puis revient
 * en ligne tendue vers le lanceur.
 *
 * Le lancer réel est côté serveur ; le client ne fait que le geste de main
 * (voir HookFeel) et la corde (HookRopeFx).
 */
public class RaftHookItem extends Item {

    /** dernier lancer (nanos) — posé côté client au release pour l'animation de main. */
    public static volatile long lastPullNanos = -1;

    public RaftHookItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (user.getItemCooldownManager().isCoolingDown(this)) {
            return TypedActionResult.fail(stack);
        }
        user.setCurrentHand(hand);
        return TypedActionResult.consume(stack);
    }

    @Override
    public int getMaxUseTime(ItemStack stack, LivingEntity user) { return 72000; }

    @Override
    public UseAction getUseAction(ItemStack stack) { return UseAction.SPEAR; }

    @Override
    public void onStoppedUsing(ItemStack stack, World world, LivingEntity user, int remainingUseTicks) {
        if (!(user instanceof PlayerEntity player)) return;

        int used = getMaxUseTime(stack, user) - remainingUseTicks;
        if (used < 5) return;   // relâché trop vite : pas de lancer

        // charge 0.25 → 1.0 (pleine charge en ~0,9 s)
        float charge = MathHelper.clamp(used / 18f, 0.25f, 1f);

        if (world.isClient) {
            lastPullNanos = System.nanoTime();   // déclenche le geste de lancer (HookFeel)
            return;
        }

        // une seule corde à la fois : relancer relâche proprement le lancer précédent
        if (world instanceof net.minecraft.server.world.ServerWorld sw) {
            for (HookProjectileEntity old : sw.getEntitiesByClass(HookProjectileEntity.class,
                    player.getBoundingBox().expand(96), h -> h.getOwner() == player)) {
                old.releaseAndDiscard();
            }
        }

        HookProjectileEntity hook = new HookProjectileEntity(Harbor.HOOK_PROJECTILE, player, world);
        Vec3d look = player.getRotationVec(1f);
        hook.setPosition(player.getEyePos().add(look.multiply(0.3)));
        float speed = 0.9f + 1.3f * charge;
        hook.setVelocity(look.x, look.y, look.z, speed, 0.5f);
        world.spawnEntity(hook);

        world.playSound(null, player.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 0.9f, 0.8f + 0.4f * charge);
        player.getItemCooldownManager().set(this, 12);
    }
}
