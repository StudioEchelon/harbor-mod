package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

/**
 * État du canon posé : orientation FINE (yaw 0-360 en float) + inclinaison
 * (pitch en float). Persisté en NBT et synchronisé au client pour le
 * BlockEntityRenderer (CannonRenderer) — le canon se rend « comme une entité »,
 * pas par crans de 90° comme un blockstate FACING.
 */
public class CannonBlockEntity extends BlockEntity {

    private float yaw = 0f;      // 0-360°, orientation du tube autour de l'axe vertical
    private float pitch = 22f;   // inclinaison : 0 = tir tendu, ~45 = mortier

    public static final float PITCH_MIN = 0f;
    public static final float PITCH_MAX = 45f;

    public CannonBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.CANNON_BE, pos, state);
    }

    public float getYaw()   { return yaw; }
    public float getPitch() { return pitch; }

    /** Fixe le cap absolu (utilisé à la pose). */
    public void setYaw(float deg) {
        yaw = deg < 0 ? deg + 360f : deg;
        sync();
    }

    /** Tourne le canon d'un petit pas fin (peut être négatif). */
    public void rotateBy(float deltaDeg) {
        yaw = MathHelper.wrapDegrees(yaw + deltaDeg);
        if (yaw < 0) yaw += 360f;
        sync();
    }

    /** Ajuste l'inclinaison, bornée [PITCH_MIN, PITCH_MAX]. */
    public void tiltBy(float deltaDeg) {
        pitch = MathHelper.clamp(pitch + deltaDeg, PITCH_MIN, PITCH_MAX);
        sync();
    }

    private void sync() {
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── persistance ────────────────────────────────────────────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putFloat("yaw", yaw);
        nbt.putFloat("pitch", pitch);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        yaw = nbt.getFloat("yaw");
        pitch = nbt.contains("pitch") ? nbt.getFloat("pitch") : 22f;
    }

    // ── synchro client (rendu) ───────────────────────────────────────────────
    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) {
        return createNbt(lookup);
    }
}
