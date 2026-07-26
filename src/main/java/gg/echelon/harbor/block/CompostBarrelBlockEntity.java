package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * BARIL DE COMPOST — slot 0 : matière végétale, slot 1 : terre produite.
 * Logique d'origine conservée : 8 unités à charger, puis 600 ticks (30 s) de
 * maturation, puis 1 bloc de terre. La barre couvre les deux phases (0-50 % =
 * remplissage, 50-100 % = maturation).
 */
public class CompostBarrelBlockEntity extends MachineBlockEntity {

    public int fill = 0;       // 0..8 unités végétales
    public int composting = 0; // ticks écoulés une fois plein

    public CompostBarrelBlockEntity(BlockPos pos, BlockState state) {
        super(HarborExNihilo.COMPOST_BARREL_BE, pos, state, MachineKind.COMPOST.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.COMPOST; }
    @Override public int progressMax() { return 100; }

    @Override
    public int progress() {
        return fill < 8 ? fill * 50 / 8 : 50 + Math.min(600, composting) * 50 / 600;
    }

    public boolean ready() { return fill >= 8 && composting >= 600; }

    public static void tick(World world, BlockPos pos, BlockState state, CompostBarrelBlockEntity be) {
        if (world.isClient) return;

        // chargement depuis le slot d'entrée (1 passe/s, pattern du projet)
        if (be.fill < 8 && world.getTime() % 20 == 0) {
            ItemStack in = be.input(0);
            if (CompostBarrelBlock.compostable(in)) {
                in.decrement(1);
                be.fill++;
                be.markDirty();
                world.setBlockState(pos, state.with(CompostBarrelBlock.LEVEL, Math.min(4, be.fill / 2)));
                world.playSound(null, pos, net.minecraft.sound.SoundEvents.BLOCK_COMPOSTER_FILL_SUCCESS,
                        net.minecraft.sound.SoundCategory.BLOCKS, 0.8f, 1f);
            }
            return;
        }
        if (be.fill < 8) return;

        // maturation
        if (be.composting < 600) {
            be.composting++;
            if (be.composting == 600) {
                be.markDirty();
                world.setBlockState(pos, state.with(CompostBarrelBlock.LEVEL, 5));
                world.playSound(null, pos, net.minecraft.sound.SoundEvents.BLOCK_COMPOSTER_READY,
                        net.minecraft.sound.SoundCategory.BLOCKS, 1f, 1f);
            } else if (be.composting % 60 == 0 && world instanceof ServerWorld sw) {
                sw.spawnParticles(ParticleTypes.COMPOSTER,
                        pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 3, 0.25, 0.1, 0.25, 0.01);
            }
            return;
        }

        // terre prête : elle tombe toute seule dans le slot de sortie
        if (world.getTime() % 20 != 0) return;
        ItemStack dirt = new ItemStack(Items.DIRT);
        if (!be.canAcceptOutput(dirt)) return;
        be.insertOutput(dirt);
        be.fill = 0;
        be.composting = 0;
        be.markDirty();
        world.setBlockState(pos, state.with(CompostBarrelBlock.LEVEL, 0));
        world.playSound(null, pos, net.minecraft.sound.SoundEvents.BLOCK_COMPOSTER_EMPTY,
                net.minecraft.sound.SoundCategory.BLOCKS, 1f, 1f);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putInt("Fill", fill);
        nbt.putInt("Compost", composting);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        fill = nbt.getInt("Fill");
        composting = nbt.getInt("Compost");
    }
}
