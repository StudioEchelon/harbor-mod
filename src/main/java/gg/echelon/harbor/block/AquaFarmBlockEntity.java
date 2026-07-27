package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAquaFarms;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

/**
 * BE partagé des trois fermes aquatiques ({@link AquaFarmBlock}) — même modèle
 * que {@link SeaPlanterBlockEntity} : culture dans le NBT ({CropItem, Growth
 * 0-100}), croissance interne throttlée, sync client. Cadences par famille :
 * <ul>
 *   <li>VERGER : lent (~20 min plein soleil) — les pommes se méritent ;</li>
 *   <li>CANNE : moyen (~10-13 min) ;</li>
 *   <li>ALGUES : rapide (~7-10 min), bonus si de l'EAU touche le bac.</li>
 * </ul>
 */
public class AquaFarmBlockEntity extends BlockEntity {

    public String crop = "";   // id d'item de la bouture plantée ("" = vide)
    public int growth = 0;     // 0..100 (100 = mûr)

    public AquaFarmBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAquaFarms.AQUA_FARM_BE, pos, state);
    }

    public void sync() {
        markDirty();
        if (world != null) world.updateListeners(pos, getCachedState(), getCachedState(), 3);
    }

    public static void tick(World world, BlockPos pos, BlockState state, AquaFarmBlockEntity be) {
        if (world.isClient || be.crop.isEmpty() || be.growth >= 100) return;
        if (world.getTime() % 240 != 0) return;   // même gate que le Potager marin
        AquaFarmBlock.Kind kind = state.getBlock() instanceof AquaFarmBlock b
                ? b.kind : AquaFarmBlock.Kind.ORCHARD;
        boolean sky = world.isSkyVisible(pos.up());
        int step = switch (kind) {
            case ORCHARD -> sky ? 1 : 1;              // ~20 min quoi qu'il arrive
            case CANE -> sky ? 2 : 1;                 // ~10 min à ciel ouvert
            case KELP -> wet(world, pos) ? 3 : 2;     // ~7 min au contact de l'eau
        };
        be.growth = Math.min(100, be.growth + step);
        be.sync();
        ((ServerWorld) world).spawnParticles(
                be.growth >= 100 ? ParticleTypes.COMPOSTER : ParticleTypes.HAPPY_VILLAGER,
                pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 3, 0.25, 0.15, 0.25, 0.01);
    }

    /** un voisin direct (ou le dessous) est-il de l'eau ? */
    private static boolean wet(World world, BlockPos pos) {
        if (world.getFluidState(pos.down()).isIn(FluidTags.WATER)) return true;
        for (Direction d : Direction.Type.HORIZONTAL) {
            if (world.getFluidState(pos.offset(d)).isIn(FluidTags.WATER)) return true;
        }
        return false;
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
        crop = nbt.getString("CropItem");
        growth = Math.max(0, Math.min(100, nbt.getInt("Growth")));
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() { return BlockEntityUpdateS2CPacket.create(this); }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) { return createNbt(lookup); }
}
