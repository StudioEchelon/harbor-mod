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
            // SOURCE UNIQUE : le collecteur filtrait les variantes… nulle part.
            // Il aspirait donc AUSSI la poudre (6), la bouée (9) et les variantes
            // gatées (10/11/12) dont DriftEntity.loot() rend une liste VIDE — il
            // les détruisait (discard) en ne rendant STRICTEMENT RIEN. Même défaut
            // que la grue, à l'envers : une liste de référence jamais consultée.
            // On appelle désormais la source de vérité au lieu de la recopier.
            if (!DriftEntity.isMachineSafe(e.variant())) continue;
            // PERF : squaredDistanceTo évite un Math.sqrt par débris et par passe.
            double d2 = e.squaredDistanceTo(center);
            if (d2 < 1.6 * 1.6) {
                // BUG : « return » coupait aussi l'ASPIRATION des autres débris
                // quand le filet était plein — les débris restaient plantés au
                // large au lieu d'être attirés. « continue » ne coupe que la
                // collecte, qui est bien la seule chose bloquée par le plein.
                if (outputFilled() >= size()) continue;   // plein : viens vider
                // le reliquat (grille presque pleine) tombe au sol au lieu de
                // disparaître : le débris est consommé, son butin ne l'est jamais.
                for (ItemStack s : DriftEntity.loot(e.variant(), world.random)) {
                    ItemStack rest = insertOutput(s);
                    if (!rest.isEmpty()) {
                        world.spawnEntity(new net.minecraft.entity.ItemEntity(
                                world, center.x, center.y + 0.8, center.z, rest));
                    }
                }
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
