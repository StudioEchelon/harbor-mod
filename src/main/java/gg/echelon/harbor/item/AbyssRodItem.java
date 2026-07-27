package gg.echelon.harbor.item;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.TripleBobberEntity;
import gg.echelon.harbor.game.Fishing;
import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/**
 * CANNE DES ABYSSES — item PÊCHEUR niveau 30. Elle ne pêche que <b>la nuit</b>
 * (les créatures des profondeurs remontent) et ne remonte QUE la table des
 * abysses : lanternfish, baudroie, encre luisante, chair de requin… 25 XP par
 * prise (vs 15). Le jour, la ligne ne mord tout simplement pas — message et
 * refus au lancer. Compatible appâts.
 */
public class AbyssRodItem extends Item implements JobGatedItem {

    public AbyssRodItem(Settings settings) { super(settings); }

    @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }
    @Override public int reqLevel() { return 30; }

    /** nuit MC : 13000-23000. */
    private static boolean isNight(World w) {
        long t = w.getTimeOfDay() % 24000L;
        return t >= 13000L && t <= 23000L;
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
        EquipmentSlot slot = hand == Hand.OFF_HAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND;

        List<TripleBobberEntity> lines = sw.getEntitiesByClass(TripleBobberEntity.class,
                pl.getBoundingBox().expand(64), b -> b.fisher() == pl && b.isDeep());
        if (!lines.isEmpty()) {                                 // ── RELEVÉ ──
            Fishing.Bait bait = null;
            int caught = 0;
            for (TripleBobberEntity b : lines) {
                if (bait == null) bait = Fishing.baitOf(stack);
                if (b.reelIn(pl, bait)) caught++;
            }
            if (caught > 0) {
                Fishing.consumeBait(pl, stack);
                Jobs.onAbyssCatch(pl, caught);
                stack.damage(caught, pl, slot);
            } else {
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                        SoundCategory.PLAYERS, 0.7f, 0.7f);
            }
            pl.getItemCooldownManager().set(this, 10);
            return TypedActionResult.success(stack);
        }

        if (!isNight(world)) {                                  // ── JOUR : rien ne mord ──
            pl.sendMessage(Text.literal("🌙 Les abysses ne mordent que la nuit…")
                    .styled(s -> s.withColor(0x6E7DA8)), true);
            pl.getItemCooldownManager().set(this, 20);
            return TypedActionResult.fail(stack);
        }

        // ── LANCER : un seul bouchon, marqué « abysses » ──
        TripleBobberEntity bob = new TripleBobberEntity(Harbor.TRIPLE_BOBBER, pl, world);
        bob.setDeep(true);
        bob.setWaitMul(Fishing.waitMul(stack));
        Vec3d look = pl.getRotationVec(1f);
        bob.setPosition(pl.getEyePos().add(look.multiply(0.4)));
        bob.setVelocity(look.x, look.y, look.z, 1.35f, 0.5f);
        world.spawnEntity(bob);
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 1.0f, 0.6f);
        stack.damage(1, pl, slot);
        pl.getItemCooldownManager().set(this, 10);
        return TypedActionResult.success(stack);
    }
}
