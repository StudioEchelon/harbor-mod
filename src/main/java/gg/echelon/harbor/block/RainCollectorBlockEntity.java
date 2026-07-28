package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

/**
 * RÉCUPÉRATEUR DE PLUIE — slot 0 : récipient à remplir, slot 1 : récipient
 * plein. Se remplit d'une charge toutes les 20 s sous l'averse (ciel dégagé),
 * 4 max ; dès qu'une gourde attend en entrée, elle se remplit toute seule.
 */
public class RainCollectorBlockEntity extends MachineBlockEntity {

    public int water;   // 0..4 charges

    public RainCollectorBlockEntity(BlockPos pos, BlockState state) {
        super(HarborRaftItems.RAIN_COLLECTOR_BE, pos, state, MachineKind.RAIN_COLLECTOR.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.RAIN_COLLECTOR; }
    @Override public int progress() { return water; }
    @Override public int progressMax() { return 4; }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;

        // collecte : 1 charge / 20 s sous la pluie
        if (world.getTime() % 400 == 0 && water < 4
                && world.isRaining() && world.isSkyVisible(pos.up())) {
            water++;
            markDirty();
        }

        // remplissage automatique du récipient posé en entrée (1 passe/s)
        if (world.getTime() % 20 != 0 || water <= 0) return;
        ItemStack in = input(0);
        if (!(in.getItem() instanceof CanteenItem canteen) || in.getCount() != 1) return;
        // le bac ne DESSALE pas : une gourde salée reste telle quelle (le
        // joueur doit passer par le purificateur, et le bloc le lui dit au clic)
        if (CanteenItem.isSalt(in)) return;
        if (canteen.isFull(in)) {
            if (canAcceptOutput(in)) {
                insertOutput(in.copy());
                setStack(0, ItemStack.EMPTY);
            }
            return;
        }
        canteen.fill(in);
        water--;
        markDirty();
        world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.0f);
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Water", water);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        water = nbt.getInt("Water");
    }
}
