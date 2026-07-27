package gg.echelon.harbor.item;

import gg.echelon.harbor.entity.UndeadBossEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * OS RITUEL MAUDIT — l'item d'invocation des 3 mini-boss.
 *
 * <p>MODE D'EMPLOI (à documenter côté wiki) : clic droit sur un bloc, la NUIT,
 * à ciel ouvert. Un des trois rois est tiré au sort et se lève sur place ; l'os
 * est consommé. En plein jour ou sous un toit, le rituel échoue et l'os est
 * conservé (message d'échec) — sinon on perdrait un item rare sur un mauvais
 * clic.</p>
 *
 * <p>Un seul boss du même type par monde ({@link UndeadBossEntity#maxPerWorld()}) :
 * si le roi tiré est déjà debout quelque part, il s'efface à son premier tick
 * et l'os n'est PAS rendu — d'où le contrôle de proximité fait ici, avant la
 * consommation.</p>
 */
public class RitualBoneItem extends Item {

    /** distance sous laquelle on refuse d'invoquer (un boss est déjà là). */
    private static final double NEARBY_BOSS_RADIUS = 96.0;

    public RitualBoneItem(Settings settings) {
        super(settings);
    }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        PlayerEntity user = ctx.getPlayer();
        if (world.isClient || user == null) return ActionResult.SUCCESS;
        ServerWorld sw = (ServerWorld) world;
        BlockPos pos = ctx.getBlockPos().up();

        if (!isNight(sw)) {
            user.sendMessage(Text.literal("§8L'os reste froid. §7Le rituel exige la nuit."), true);
            return ActionResult.FAIL;
        }
        if (!sw.isSkyVisible(pos)) {
            user.sendMessage(Text.literal("§8L'os reste froid. §7Il lui faut le ciel."), true);
            return ActionResult.FAIL;
        }
        if (!sw.getEntitiesByClass(UndeadBossEntity.class,
                user.getBoundingBox().expand(NEARBY_BOSS_RADIUS), e -> e.isAlive()).isEmpty()) {
            user.sendMessage(Text.literal("§8Un roi arpente déjà ces eaux."), true);
            return ActionResult.FAIL;
        }

        EntityType<? extends UndeadBossEntity> pick = switch (sw.random.nextInt(3)) {
            case 0 -> gg.echelon.harbor.HarborUndead.SKELETON_KING;
            case 1 -> gg.echelon.harbor.HarborUndead.ZOMBIE_KING;
            default -> gg.echelon.harbor.HarborUndead.DROWNED_ADMIRAL;
        };
        UndeadBossEntity boss = pick.create(sw);
        if (boss == null) return ActionResult.FAIL;
        boss.refreshPositionAndAngles(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
                sw.random.nextFloat() * 360f, 0);
        boss.setTarget(user);
        sw.spawnEntity(boss);

        sw.spawnParticles(ParticleTypes.SOUL, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                80, 1.2, 1.5, 1.2, 0.08);
        sw.spawnParticles(ParticleTypes.SOUL_FIRE_FLAME, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5,
                40, 0.8, 1.2, 0.8, 0.05);
        sw.playSound(null, pos, SoundEvents.BLOCK_RESPAWN_ANCHOR_DEPLETE.value(),
                SoundCategory.HOSTILE, 1.4f, 0.6f);

        ctx.getStack().decrement(1);
        return ActionResult.CONSUME;
    }

    private static boolean isNight(ServerWorld world) {
        long tod = world.getTimeOfDay() % 24000L;
        return tod > 13000 && tod < 23000;
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7Clic droit au sol, §fla nuit§7, §fà ciel ouvert§7."));
        tooltip.add(Text.literal("§7Réveille §cun des trois rois §7au hasard."));
        tooltip.add(Text.literal("§8Sans effet si un roi est déjà éveillé."));
    }
}
