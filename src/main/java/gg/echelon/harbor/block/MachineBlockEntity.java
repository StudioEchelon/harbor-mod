package gg.echelon.harbor.block;

import gg.echelon.harbor.screen.HarborMachineScreenHandler;
import gg.echelon.harbor.screen.ImplementedInventory;
import gg.echelon.harbor.screen.MachineKind;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventories;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.screen.PropertyDelegate;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/**
 * SOCLE des machines Harbor à interface : inventaire persistant (NBT),
 * PropertyDelegate de progression, ouverture de l'écran générique.
 *
 * Les sous-classes gardent leur logique de transformation d'origine ; elles ne
 * font que la rebrancher sur les slots (au lieu de la main du joueur).
 */
public abstract class MachineBlockEntity extends BlockEntity
        implements ImplementedInventory, ExtendedScreenHandlerFactory<MachineKind> {

    private final DefaultedList<ItemStack> items;

    /** {progress, max} — la seule donnée poussée au client par frame de GUI. */
    protected final PropertyDelegate props = new PropertyDelegate() {
        @Override public int get(int index) { return index == 0 ? progress() : progressMax(); }
        @Override public void set(int index, int value) { }
        @Override public int size() { return 2; }
    };

    protected MachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots) {
        super(type, pos, state);
        this.items = DefaultedList.ofSize(slots, ItemStack.EMPTY);
    }

    /** identité de la machine (slots, filtres, textes). */
    public abstract MachineKind kind();

    /** avancement courant, unités libres. */
    public abstract int progress();

    /** valeur pleine de la barre. */
    public abstract int progressMax();

    @Override
    public DefaultedList<ItemStack> getItems() { return items; }

    // ── helpers entrées / sorties ────────────────────────────────────

    protected ItemStack input(int i) { return items.get(i); }

    protected int outputStart() { return kind().inputs(); }

    /** peut-on loger entièrement cette pile dans les sorties ? */
    protected boolean canAcceptOutput(ItemStack stack) {
        if (stack.isEmpty()) return true;
        int remaining = stack.getCount();
        for (int i = outputStart(); i < items.size(); i++) {
            ItemStack slot = items.get(i);
            if (slot.isEmpty()) return true;
            if (ItemStack.areItemsAndComponentsEqual(slot, stack)) {
                remaining -= slot.getMaxCount() - slot.getCount();
                if (remaining <= 0) return true;
            }
        }
        return false;
    }

    /** range la pile dans les sorties ; renvoie ce qui n'a pas tenu. */
    protected ItemStack insertOutput(ItemStack stack) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack rest = stack.copy();
        for (int i = outputStart(); i < items.size() && !rest.isEmpty(); i++) {
            ItemStack slot = items.get(i);
            if (slot.isEmpty()) {
                items.set(i, rest.copy());
                rest = ItemStack.EMPTY;
            } else if (ItemStack.areItemsAndComponentsEqual(slot, rest)) {
                int room = slot.getMaxCount() - slot.getCount();
                int move = Math.min(room, rest.getCount());
                if (move > 0) {
                    slot.increment(move);
                    rest.decrement(move);
                }
            }
        }
        if (rest.getCount() != stack.getCount()) markDirty();
        return rest;
    }

    /**
     * pile « en cours de transformation », pour le HUD WAILA : la première
     * entrée non vide, sinon (machines sans entrée : filet, collecteur) la
     * première sortie non vide. Peut être vide.
     */
    public ItemStack wailaCurrent() {
        for (int i = 0; i < outputStart(); i++) {
            if (!items.get(i).isEmpty()) return items.get(i);
        }
        for (int i = outputStart(); i < items.size(); i++) {
            if (!items.get(i).isEmpty()) return items.get(i);
        }
        return ItemStack.EMPTY;
    }

    /** nombre de piles non vides dans les sorties (jauges « filet plein »). */
    protected int outputFilled() {
        int n = 0;
        for (int i = outputStart(); i < items.size(); i++) if (!items.get(i).isEmpty()) n++;
        return n;
    }

    // ── inventaire ───────────────────────────────────────────────────

    @Override
    public boolean canPlayerUse(PlayerEntity player) {
        return world != null && world.getBlockEntity(pos) == this
                && player.squaredDistanceTo(Vec3d.ofCenter(pos)) <= 64.0;
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        Inventories.writeNbt(nbt, items, registries);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        items.clear();
        Inventories.readNbt(nbt, items, registries);
    }

    // ── ouverture de l'écran ─────────────────────────────────────────

    @Override
    public Text getDisplayName() { return Text.translatable(kind().titleKey()); }

    @Override
    public MachineKind getScreenOpeningData(ServerPlayerEntity player) { return kind(); }

    @Override
    public ScreenHandler createMenu(int syncId, PlayerInventory inv, PlayerEntity player) {
        return new HarborMachineScreenHandler(syncId, inv, this, kind(), props);
    }
}
