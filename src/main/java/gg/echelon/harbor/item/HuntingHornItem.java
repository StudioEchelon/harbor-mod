package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Jobs;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;

/**
 * COR DE CHASSE — item signature du CHASSEUR (niveau 15).
 *
 * <p>Clic droit : sonne la traque sur un rayon de 24 blocs. Tous les hostiles
 * à portée (12 max) sont <b>MARQUÉS</b> — contour lumineux visible à travers
 * les blocs (effet vanilla {@code GLOWING}, 30 s) et jambes coupées
 * ({@code SLOWNESS I}, 5 s) : plus rien ne fuit hors de vue. Le chasseur, lui,
 * est galvanisé ({@code STRENGTH I}, 10 s) — c'est ainsi qu'on obtient les
 * « dégâts accrus » demandés <b>sans toucher au système de mêlée existant</b>.</p>
 *
 * <p>Aucune XP n'est donnée par le cor lui-même (sinon : ferme à clics). Les
 * kills qui suivent rapportent l'XP chasseur habituelle, spawner compris dans
 * l'anti-abus existant.</p>
 */
public class HuntingHornItem extends Item implements JobGatedItem {

    private static final double RADIUS = 24.0;
    private static final int MAX_TARGETS = 12;
    private static final int COOLDOWN = 600;   // 30 s

    public HuntingHornItem(Settings settings) { super(settings); }

    @Override public Jobs.Job job() { return Jobs.Job.CHASSEUR; }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        if (user.getItemCooldownManager().isCoolingDown(this)) return TypedActionResult.fail(stack);
        if (!JobGatedItem.check(user, this)) return TypedActionResult.fail(stack);
        if (!(world instanceof ServerWorld sw)) return TypedActionResult.pass(stack);

        int marked = 0;
        Box box = user.getBoundingBox().expand(RADIUS);
        for (HostileEntity mob : sw.getEntitiesByClass(HostileEntity.class, box,
                m -> m.isAlive() && m.squaredDistanceTo(user) <= RADIUS * RADIUS)) {
            if (marked >= MAX_TARGETS) break;
            mob.addStatusEffect(new StatusEffectInstance(StatusEffects.GLOWING, 600, 0, false, false, true));
            mob.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 100, 0, false, true, true));
            sw.spawnParticles(ParticleTypes.ANGRY_VILLAGER,
                    mob.getX(), mob.getEyeY() + 0.5, mob.getZ(), 3, 0.2, 0.2, 0.2, 0.01);
            marked++;
        }

        user.addStatusEffect(new StatusEffectInstance(StatusEffects.STRENGTH, 200, 0, false, true, true));
        world.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_BELL_USE,
                SoundCategory.PLAYERS, 1.4f, 0.55f);
        user.sendMessage(Text.literal(marked > 0
                        ? "📯 Traque sonnée — " + marked + " proie(s) marquée(s)"
                        : "📯 Traque sonnée — aucune proie en vue")
                .styled(s -> s.withColor(0xC08A3E)), true);

        stack.damage(1, user, hand == Hand.OFF_HAND ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);
        user.getItemCooldownManager().set(this, COOLDOWN);
        return TypedActionResult.success(stack);
    }
}
