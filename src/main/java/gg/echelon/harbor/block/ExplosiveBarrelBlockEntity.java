package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Baril de poudre avec MÈCHE : un coup ou une flèche l'allume (sifflement TNT,
 * étincelles), il tremble, puis saute. Synchronisé au client pour l'anim.
 */
public class ExplosiveBarrelBlockEntity extends BlockEntity {

    /** -1 = dormant, sinon ticks restants avant l'explosion. */
    public int fuse = -1;

    public ExplosiveBarrelBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.EXPLOSIVE_BARREL_BE, pos, state);
    }

    /** Allume la mèche (ne la rallonge jamais). */
    public void prime(int ticks) {
        if (world == null || world.isClient) return;
        if (fuse >= 0 && fuse <= ticks) return;
        fuse = ticks;
        world.playSound(null, pos, SoundEvents.ENTITY_TNT_PRIMED, SoundCategory.BLOCKS, 1f, 1.1f);
        markDirty();
        world.updateListeners(pos, getCachedState(), getCachedState(), 3);
    }

    public static void tick(World world, BlockPos pos, BlockState state, ExplosiveBarrelBlockEntity be) {
        if (world.isClient || be.fuse < 0) return;
        if (world instanceof ServerWorld sw && be.fuse % 2 == 0) {
            // étincelles au bout de la mèche
            sw.spawnParticles(ParticleTypes.FLAME, pos.getX() + 0.5, pos.getY() + 1.12, pos.getZ() + 0.5,
                    2, 0.05, 0.05, 0.05, 0.01);
            sw.spawnParticles(ParticleTypes.SMOKE, pos.getX() + 0.5, pos.getY() + 1.15, pos.getZ() + 0.5,
                    1, 0.04, 0.06, 0.04, 0.01);
        }
        if (--be.fuse < 0) {
            ExplosiveBarrelBlock.detonate(world, pos);
        }
    }

    // ── sync client (anim de tremblement dans le renderer)
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putInt("Fuse", fuse);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        fuse = nbt.contains("Fuse") ? nbt.getInt("Fuse") : -1;
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) {
        return createNbt(lookup);
    }
}
