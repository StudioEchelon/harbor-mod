package gg.echelon.harbor.block;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * SONAR : clic droit = ping. Détecte l'épave engloutie la plus proche
 * (300 blocs) : direction + distance. Trois pings résonnent dans l'eau.
 */
public class SonarBlock extends Block {

    public SonarBlock(Settings settings) { super(settings); }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) return ActionResult.SUCCESS;
        ServerWorld sw = (ServerWorld) world;
        sw.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), SoundCategory.BLOCKS, 1f, 0.6f);
        sw.spawnParticles(ParticleTypes.SONIC_BOOM, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5,
                1, 0, 0, 0, 0);

        BlockPos wreck = gg.echelon.harbor.game.Wrecks.nearest(sw, pos, 300);
        if (wreck == null) {
            gg.echelon.harbor.game.Notify.action(player, Text.literal("§7📡 …silence. Aucune épave à moins de 300 m."));
            return ActionResult.SUCCESS;
        }
        double dx = wreck.getX() - pos.getX(), dz = wreck.getZ() - pos.getZ();
        double dist = Math.hypot(dx, dz);
        String dir = direction(dx, dz);
        gg.echelon.harbor.game.Notify.info(player, Text.literal("§b📡 ÉCHO ! §fÉpave engloutie : §e" + dir
                + " §f(" + (int) dist + " m) §7— casque de plongée conseillé."));
        sw.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), SoundCategory.BLOCKS, 1f, 1.4f);
        return ActionResult.SUCCESS;
    }

    private static String direction(double dx, double dz) {
        double a = Math.toDegrees(Math.atan2(dx, -dz));   // 0 = nord
        a = (a + 360) % 360;
        String[] dirs = {"NORD", "NORD-EST", "EST", "SUD-EST", "SUD", "SUD-OUEST", "OUEST", "NORD-OUEST"};
        return dirs[(int) Math.round(a / 45.0) % 8];
    }
}
