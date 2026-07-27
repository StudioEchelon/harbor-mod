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
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/**
 * SOCLE des machines Harbor à interface : inventaire persistant (NBT),
 * PropertyDelegate de progression, ouverture de l'écran générique.
 *
 * Les sous-classes gardent leur logique de transformation d'origine ; elles ne
 * font que la rebrancher sur les slots (au lieu de la main du joueur).
 *
 * <p>SidedInventory : toutes les machines s'ENCHAÎNENT à l'entonnoir vanilla —
 * insertion uniquement dans les entrées (filtrées par {@link MachineKind}),
 * extraction uniquement depuis les sorties. Filet → coffre, compost → tamis…
 */
public abstract class MachineBlockEntity extends BlockEntity
        implements ImplementedInventory, net.minecraft.inventory.SidedInventory,
        ExtendedScreenHandlerFactory<MachineKind> {

    private final DefaultedList<ItemStack> items;
    private int[] allSlots;   // cache pour getAvailableSlots

    /** {progress, max, fuel, fuelMax} — la seule donnée poussée au client par frame de GUI. */
    protected final PropertyDelegate props = new PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> progress();
                case 1 -> progressMax();
                case 2 -> fuelTicks();
                default -> fuelTicksMax();
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return 4; }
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

    /** réserve de carburant restante (ticks) — 0 pour les machines sans carburant. */
    public int fuelTicks() { return 0; }

    /** taille de la dernière recharge de carburant (jauge pleine). */
    public int fuelTicksMax() { return 0; }

    @Override
    public DefaultedList<ItemStack> getItems() { return items; }

    // ── enchaînement entonnoir (SidedInventory) ──────────────────────

    @Override
    public int[] getAvailableSlots(Direction side) {
        if (allSlots == null) {
            allSlots = new int[items.size()];
            for (int i = 0; i < allSlots.length; i++) allSlots[i] = i;
        }
        return allSlots;
    }

    /** l'entonnoir ne remplit QUE les entrées, avec le filtre de la machine. */
    @Override
    public boolean canInsert(int slot, ItemStack stack, Direction dir) {
        return slot < kind().inputs() && kind().acceptsAt(slot, stack);
    }

    /** l'entonnoir ne vide QUE les sorties (jamais le carburant ni l'entrée). */
    @Override
    public boolean canExtract(int slot, ItemStack stack, Direction dir) {
        return slot >= outputStart();
    }

    /** garde-fou : même hors entonnoir, un slot d'entrée refuse ce qui n'y va pas. */
    @Override
    public boolean isValid(int slot, ItemStack stack) {
        return slot >= outputStart() || kind().acceptsAt(slot, stack);
    }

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
