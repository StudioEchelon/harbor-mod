package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * FILET DE PÊCHE — 4 slots de sortie (les prises). La table de pêche d'origine
 * est conservée ; les prises tombent maintenant dans les slots (sync client
 * pour le rendu des poissons dans le filet).
 */
public class FishingNetBlockEntity extends MachineBlockEntity {

    public FishingNetBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.FISHING_NET_BE, pos, state, MachineKind.FISHING_NET.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.FISHING_NET; }
    @Override public int progress() { return catchCount(); }
    @Override public int progressMax() { return 4; }

    /** nombre de slots occupés (jauge « filet plein »). */
    public int catchCount() { return outputFilled(); }

    /** les prises non vides, pour le rendu et les events. */
    public List<ItemStack> catches() {
        List<ItemStack> out = new ArrayList<>(4);
        for (int i = 0; i < size(); i++) if (!getStack(i).isEmpty()) out.add(getStack(i));
        return out;
    }

    /** ajoute une prise ; false si le filet est plein. */
    public boolean addCatch(ItemStack stack) {
        return insertOutput(stack).isEmpty();
    }

    public void sync() {
        markDirty();
        if (world != null) world.updateListeners(pos, getCachedState(), getCachedState(), 3);
    }

    public static void tick(World world, BlockPos pos, BlockState state, FishingNetBlockEntity be) {
        // PERF : catchCount() parcourt les slots de sortie ; il était évalué AVANT
        // le gate « % 20 », donc 19 ticks sur 20 pour rien, sur chaque filet.
        if (world.isClient) return;
        if (world.getTime() % 20 != 0) return;

        // ÇA A MORDU : tant qu'une prise attend, le filet frétille — petites
        // éclaboussures toutes les ~5 s + clapotis discret, visible de loin.
        int caught = be.catchCount();
        if (caught > 0 && world.getTime() % 100 == 0) {
            ((ServerWorld) world).spawnParticles(ParticleTypes.SPLASH,
                    pos.getX() + 0.5, pos.getY() + 0.15, pos.getZ() + 0.5,
                    2 + caught, 0.3, 0.05, 0.3, 0.04);
            if (world.random.nextFloat() < 0.5f) {
                world.playSound(null, pos, SoundEvents.ENTITY_FISH_SWIM, SoundCategory.BLOCKS, 0.35f, 1.3f);
            }
        }

        if (caught >= 4) return;
        if (!world.getFluidState(pos.down()).isIn(FluidTags.WATER)) return;
        // ~1 prise / 60-90 s par filet
        if (world.random.nextFloat() > 1f / 75f) return;

        // table de prises : vanilla + poissons crus Harbor (débouché cuisine).
        float r = world.random.nextFloat();
        ItemStack take = r < 0.20f ? new ItemStack(Items.COD)
                : r < 0.36f ? new ItemStack(Items.SALMON)
                : r < 0.50f ? new ItemStack(gg.echelon.harbor.HarborFoods.RAW_LANTERNFISH)
                : r < 0.60f ? new ItemStack(Items.KELP, 2)
                : r < 0.68f ? new ItemStack(gg.echelon.harbor.HarborFoods.RAW_SHARK_MEAT)
                : r < 0.76f ? new ItemStack(Items.TROPICAL_FISH)
                : r < 0.83f ? new ItemStack(Items.BONE)
                : r < 0.88f ? new ItemStack(Items.PUFFERFISH)
                : r < 0.94f ? new ItemStack(gg.echelon.harbor.HarborFoods.RAW_ANGLERFISH)
                : new ItemStack(Items.EMERALD);
        be.addCatch(take);
        be.sync();
        // XP pêcheur : le filet n'a pas de propriétaire → crédite le joueur le plus proche
        gg.echelon.harbor.game.Jobs.onNetCatch((ServerWorld) world, pos);
        ((ServerWorld) world).spawnParticles(ParticleTypes.SPLASH,
                pos.getX() + 0.5, pos.getY() + 0.2, pos.getZ() + 0.5, 10, 0.35, 0.1, 0.35, 0.08);
        world.playSound(null, pos, SoundEvents.ENTITY_FISHING_BOBBER_SPLASH, SoundCategory.BLOCKS, 0.6f, 1.1f);
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() { return BlockEntityUpdateS2CPacket.create(this); }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup lookup) { return createNbt(lookup); }
}
