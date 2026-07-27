package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * TAMIS — slot 0 : matériau (terre/gravier/sable/sable des âmes/poudre),
 * slots 1-4 : récolte. Le matériau est aspiré du slot d'entrée, tamisé à
 * 1 %/s, et les tirages pondérés d'origine atterrissent dans les sorties.
 */
public class SieveBlockEntity extends MachineBlockEntity {

    public String material = "";  // id d'item en cours de tamisage ("" = vide)
    public int progress = 0;      // 0..100

    public SieveBlockEntity(BlockPos pos, BlockState state) {
        super(HarborExNihilo.SIEVE_BE, pos, state, MachineKind.SIEVE.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.SIEVE; }
    @Override public int progress() { return progress; }
    @Override public int progressMax() { return 100; }

    /** tick passif : ~1 % par seconde → tamisage complet en ~100 s. */
    public static void tick(World world, BlockPos pos, BlockState state, SieveBlockEntity be) {
        if (world.isClient) return;
        if (world.getTime() % 20 != 0) return;   // pattern du projet : 1 passe/s

        if (be.material.isEmpty()) {
            ItemStack in = be.input(0);
            if (in.isEmpty() || !HarborExNihilo.siftable(in.getItem())) return;
            if (be.outputFull()) return;         // pas de charge si la récolte n'a pas de place
            be.material = Registries.ITEM.getId(in.getItem()).toString();
            be.progress = 0;
            in.decrement(1);
            be.markDirty();
            world.playSound(null, pos, SoundEvents.BLOCK_GRAVEL_PLACE, SoundCategory.BLOCKS, 0.8f, 1.0f);
            return;
        }

        be.progress += 1;
        // PERF : markDirty() marque le chunk « à sauvegarder ». L'appeler à
        // CHAQUE incrément (100 fois d'affilée, par tamis) forçait une
        // resauvegarde continue du chunk. Un palier tous les 10 % suffit :
        // au pire on perd < 10 % de progression au déchargement.
        if (be.progress % 10 == 0 || be.progress >= 100) be.markDirty();
        if (be.progress >= 100) HarborExNihilo.finishSieve(world, pos, be);
    }

    /** plus aucune sortie libre ? (on évite de tamiser dans le vide). */
    public boolean outputFull() {
        for (int i = outputStart(); i < size(); i++) if (getStack(i).isEmpty()) return false;
        return true;
    }

    /** range un tirage dans les sorties ; le reliquat éventuel est renvoyé. */
    public ItemStack deposit(ItemStack stack) { return insertOutput(stack); }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.writeNbt(nbt, lookup);
        nbt.putString("Material", material);
        nbt.putInt("Progress", progress);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
        super.readNbt(nbt, lookup);
        material = nbt.getString("Material");
        progress = nbt.getInt("Progress");
    }
}
