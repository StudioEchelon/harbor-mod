package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

/**
 * PURIFICATEUR D'EAU — slot 0 : récipient à remplir, slot 1 : récipient plein.
 * Distillation d'origine conservée (600 ticks la charge, 3 en réserve) ; la
 * gourde posée en entrée se remplit toute seule dès qu'une charge est prête.
 */
public class PurifierBlockEntity extends MachineBlockEntity {

    public int charges = 0;
    private int distill = 0;

    public PurifierBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.PURIFIER_BE, pos, state, MachineKind.PURIFIER.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.PURIFIER; }
    @Override public int progress() { return distill; }
    @Override public int progressMax() { return 600; }

    public int pct() { return distill * 100 / 600; }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;

        if (charges < 3) {
            distill++;
            if (distill >= 600) {
                distill = 0;
                charges++;
                markDirty();
            }
            if (distill % 50 == 0) {
                world.spawnParticles(ParticleTypes.FALLING_WATER,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 2, 0.2, 0.05, 0.2, 0);
                if (charges < 3 && distill % 200 == 0) {
                    world.spawnParticles(ParticleTypes.CLOUD,
                            pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 1, 0.05, 0.05, 0.05, 0.01);
                }
            }
        }

        // remplissage automatique du récipient posé en entrée (1 passe/s)
        if (world.getTime() % 20 != 0) return;
        ItemStack in = input(0);
        if (!(in.getItem() instanceof CanteenItem canteen) || in.getCount() != 1) return;
        if (canteen.isFull(in)) {
            if (canAcceptOutput(in)) {
                insertOutput(in.copy());
                setStack(0, ItemStack.EMPTY);
            }
            return;
        }
        if (charges <= 0) return;
        canteen.fill(in);
        charges--;
        markDirty();
        world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.1f);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Charges", charges);
        nbt.putInt("Progress", distill);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        charges = nbt.getInt("Charges");
        distill = nbt.getInt("Progress");
    }
}
