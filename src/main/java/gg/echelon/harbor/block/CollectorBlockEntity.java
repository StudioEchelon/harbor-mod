package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.entity.DriftEntity;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/**
 * COLLECTEUR DE DÉBRIS — 24 slots de sortie. Aspire les DriftEntity dans un
 * rayon de 7 blocs (logique d'origine) et engrange leur butin dans la grille ;
 * clic droit → interface pour tout récupérer d'un coup.
 */
public class CollectorBlockEntity extends MachineBlockEntity {

    public CollectorBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.COLLECTOR_BE, pos, state, MachineKind.COLLECTOR.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.COLLECTOR; }
    @Override public int progress() { return outputFilled(); }
    @Override public int progressMax() { return MachineKind.COLLECTOR.outputs(); }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 10 != 0) return;

        Vec3d center = Vec3d.ofCenter(pos);
        for (DriftEntity e : world.getEntitiesByClass(DriftEntity.class,
                new Box(pos).expand(7), x -> true)) {
            // PERF : squaredDistanceTo évite un Math.sqrt par débris et par passe.
            double d2 = e.squaredDistanceTo(center);
            if (d2 < 1.6 * 1.6) {
                // BUG : « return » coupait aussi l'ASPIRATION des autres débris
                // quand le filet était plein — les débris restaient plantés au
                // large au lieu d'être attirés. « continue » ne coupe que la
                // collecte, qui est bien la seule chose bloquée par le plein.
                if (outputFilled() >= size()) continue;   // plein : viens vider
                for (ItemStack s : DriftEntity.loot(e.variant(), world.random)) insertOutput(s);
                markDirty();
                e.discard();
                world.spawnParticles(ParticleTypes.SPLASH, center.x, center.y + 0.4, center.z,
                        16, 0.5, 0.2, 0.5, 0.1);
                world.playSound(null, pos, SoundEvents.BLOCK_WOOL_PLACE, SoundCategory.BLOCKS, 0.9f, 0.8f);
            } else {
                // aspiration douce vers le filet
                Vec3d pull = center.subtract(e.getPos()).normalize().multiply(0.10);
                e.setVelocity(e.getVelocity().add(pull.x, 0, pull.z));
                e.velocityDirty = true;
                // sillage discret : on VOIT le courant qui happe le débris
                if (world.random.nextFloat() < 0.18f) {
                    world.spawnParticles(ParticleTypes.BUBBLE,
                            e.getX(), e.getY() + 0.1, e.getZ(), 1, 0.1, 0.02, 0.1, 0.0);
                }
            }
        }
    }
}
