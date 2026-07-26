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
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * BE du bac de culture AUTONOME : la culture vit dans le NBT du bloc
 * ({CropItem, Growth 0-100}) → elle survit au transport (voile entité,
 * déplacement pas-à-pas, piston…). Croissance interne, sync client (rendu).
 */
public class SeaPlanterBlockEntity extends BlockEntity {

    public String crop = "";   // id d'item de la graine plantée ("" = vide)
    public int growth = 0;     // 0..100 (100 = mûr)

    public SeaPlanterBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.SEA_PLANTER_BE, pos, state);
    }

    public void sync() {
        markDirty();
        if (world != null) world.updateListeners(pos, getCachedState(), getCachedState(), 3);
    }

    public static void tick(World world, BlockPos pos, BlockState state, SeaPlanterBlockEntity be) {
        if (world.isClient || be.crop.isEmpty() || be.growth >= 100) return;
        // ~1 stade vanilla / 2-3 min : plein cycle ≈ 20 min couvert, 10 min à ciel ouvert
        if (world.getTime() % 240 == 0) {
            boolean sky = world.isSkyVisible(pos.up());
            be.growth = Math.min(100, be.growth + (sky ? 2 : 1));
            be.sync();
            ((ServerWorld) world).spawnParticles(
                    be.growth >= 100 ? ParticleTypes.COMPOSTER : ParticleTypes.HAPPY_VILLAGER,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 3, 0.25, 0.15, 0.25, 0.01);
        }
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putString("CropItem", crop);
        nbt.putInt("Growth", growth);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        if (nbt.contains("CropItem")) {
            crop = nbt.getString("CropItem");
            growth = nbt.getInt("Growth");
        } else {
            // legacy : ancien format {Crop int 1-4, Growth 0-7}
            crop = switch (nbt.getInt("Crop")) {
                case 1 -> "minecraft:wheat_seeds";
                case 2 -> "minecraft:carrot";
                case 3 -> "minecraft:potato";
                case 4 -> "minecraft:beetroot_seeds";
                default -> "";
            };
            growth = Math.min(100, nbt.getInt("Growth") * 100 / 7);
        }
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() { return BlockEntityUpdateS2CPacket.create(this); }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) { return createNbt(lookup); }
}
