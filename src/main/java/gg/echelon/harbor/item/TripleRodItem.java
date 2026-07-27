package gg.echelon.harbor.item;

import gg.echelon.harbor.Harbor;
import gg.echelon.harbor.entity.TripleBobberEntity;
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
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/**
 * CANNE À TROIS HAMEÇONS — item signature du PÊCHEUR (niveau 15).
 *
 * <p>Clic droit : lance <b>trois bouchons</b> ({@link TripleBobberEntity}) en
 * ÉVENTAIL (−13°, 0°, +13° de lacet, plus une légère dispersion de tangage).
 * Chaque ligne pêche indépendamment, avec sa propre attente et sa propre
 * touche. Second clic droit : on relève <b>les trois d'un coup</b> ; chaque
 * ligne ferrée livre sa prise.</p>
 *
 * <p><b>Équilibre</b> : trois prises d'un même relevé rapportent 15 + 6 + 6 XP
 * (au lieu de 3 × 15) et une seule roulette de « prise bonus » — voir
 * {@link Jobs#onTripleRodCatch}. La canne fait gagner du temps, pas de l'XP.</p>
 */
public class TripleRodItem extends Item implements JobGatedItem {

    /** ouverture de l'éventail, en degrés de lacet. */
    private static final float SPREAD = 13f;
    private static final float SPEED = 1.35f;

    public TripleRodItem(Settings settings) { super(settings); }

    @Override public Jobs.Job job() { return Jobs.Job.PECHEUR; }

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
                pl.getBoundingBox().expand(64), b -> b.fisher() == pl && !b.isDeep());

        if (!lines.isEmpty()) {                       // ── RELEVÉ ──
            gg.echelon.harbor.game.Fishing.Bait bait = gg.echelon.harbor.game.Fishing.baitOf(stack);
            int caught = 0;
            for (TripleBobberEntity b : lines) if (b.reelIn(pl, bait)) caught++;
            if (caught > 0) gg.echelon.harbor.game.Fishing.consumeBait(pl, stack); // 1 appât / relevé
            Jobs.onTripleRodCatch(pl, caught);
            if (caught == 0) {
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE,
                        SoundCategory.PLAYERS, 0.7f, 0.85f);
            } else {
                pl.sendMessage(Text.literal("🎣 " + caught + " ligne(s) ferrée(s)")
                        .styled(s -> s.withColor(0x5AC8E6)), true);
                stack.damage(caught, pl, slot);
            }
            pl.getItemCooldownManager().set(this, 10);
            return TypedActionResult.success(stack);
        }

        // ── LANCER : 3 bouchons en éventail ──
        float waitMul = gg.echelon.harbor.game.Fishing.waitMul(stack);
        for (float yawOff : new float[]{-SPREAD, 0f, SPREAD}) {
            TripleBobberEntity bob = new TripleBobberEntity(Harbor.TRIPLE_BOBBER, pl, world);
            bob.setWaitMul(waitMul);
            Vec3d look = look(pl, yawOff);
            bob.setPosition(pl.getEyePos().add(look.multiply(0.4)));
            bob.setVelocity(look.x, look.y, look.z, SPEED, 0.6f);
            world.spawnEntity(bob);
        }
        world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_FISHING_BOBBER_THROW,
                SoundCategory.PLAYERS, 1.0f, 0.75f);
        stack.damage(1, pl, slot);
        pl.getItemCooldownManager().set(this, 10);
        return TypedActionResult.success(stack);
    }

    /** vecteur de visée pivoté de {@code yawOff} degrés (éventail horizontal). */
    private static Vec3d look(PlayerEntity pl, float yawOff) {
        float yaw = (pl.getYaw() + yawOff) * MathHelper.RADIANS_PER_DEGREE;
        float pitch = pl.getPitch() * MathHelper.RADIANS_PER_DEGREE;
        float cosP = MathHelper.cos(pitch);
        return new Vec3d(-MathHelper.sin(yaw) * cosP, -MathHelper.sin(pitch),
                MathHelper.cos(yaw) * cosP);
    }
}
