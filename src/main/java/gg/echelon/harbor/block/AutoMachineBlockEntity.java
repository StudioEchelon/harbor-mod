package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAutomation;
import gg.echelon.harbor.screen.HarborMachineScreenHandler;
import gg.echelon.harbor.screen.MachineKind;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.SidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/**
 * Socle commun des trois machines d'automatisation (foreuse / concasseur /
 * scie) : inventaire {@link SidedInventory}, réserve de carburant, minuteur
 * gaté à 1 tick/s (pattern {@code HatcheryBlockEntity}) et drapeau
 * {@code working} SYNCHRONISÉ au client — c'est lui qui fait tourner la tête
 * de forage, les rouleaux et la lame dans les BlockEntityRenderers.
 *
 * <p>Les sous-classes n'implémentent que {@link #work(ServerWorld)} (le gros
 * travail, appelé à l'échéance) et {@link #idleTick(ServerWorld)} (effets
 * ambiants, appelé 1×/s).</p>
 */
public abstract class AutoMachineBlockEntity extends BlockEntity
        implements SidedInventory, ExtendedScreenHandlerFactory<MachineKind> {

    /**
     * VEILLEUSE — doctrine du phare et de la grue. Sans carburant, la machine ne
     * s'ARRÊTE pas : elle ne fait qu'un cycle utile sur {@value #IDLE_SLOWDOWN}.
     * Le carburant n'est pas un interrupteur, c'est un BOOST (×3).
     *
     * <p>Motif : une machine posée qui ne fait strictement rien, sans bruit ni
     * particule, est indiscernable d'une machine cassée — le joueur ne pense
     * jamais à la nourrir, il la casse.</p>
     */
    public static final int IDLE_SLOWDOWN = 3;

    protected final DefaultedList<ItemStack> items;
    protected int fuel;
    protected int timer;
    /** durée du cycle EN COURS (les foreuses tirent chaque cycle au hasard) —
     *  sert de borne pleine à la flèche de progression de l'écran. */
    private int cycleLen;
    /** cycles déjà sautés en veilleuse (persisté : sinon un rechargement de chunk le remet à 0 et la veilleuse n'aboutit JAMAIS). */
    private int idleCycles;
    /** vrai quand la machine a de quoi travailler : lu par le BER. */
    protected boolean working;

    protected AutoMachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots) {
        super(type, pos, state);
        this.items = DefaultedList.ofSize(slots, ItemStack.EMPTY);
        this.timer = this.cycleLen = cycleTicks();
    }

    /**
     * ÉCRAN — {progress, max, fuel, FUEL_CAP}, poussé au client par le
     * ScreenHandler pendant que l'écran est ouvert (même contrat que
     * {@code MachineBlockEntity.props}, taille 4 = {@code MachineKind.propCount()}).
     */
    protected final net.minecraft.screen.PropertyDelegate props =
            new net.minecraft.screen.PropertyDelegate() {
        @Override public int get(int index) {
            return switch (index) {
                case 0 -> Math.max(0, cycleLen - Math.max(0, timer));
                case 1 -> Math.max(1, cycleLen);
                case 2 -> fuel;
                default -> HarborAutomation.FUEL_CAP;
            };
        }
        @Override public void set(int index, int value) { }
        @Override public int size() { return 4; }
    };

    // ── à implémenter ─────────────────────────────────────────────────────
    /** identité écran de la machine (slots, filtres, textes). */
    public abstract MachineKind kind();

    /** durée nominale d'un cycle en ticks (peut être randomisée par la sous-classe). */
    protected abstract int cycleTicks();

    /** un cycle de travail ; rend {@code true} si la machine a réellement produit. */
    protected abstract boolean work(ServerWorld world);

    /** effets ambiants pendant que la machine tourne (appelé 1×/s). */
    protected void idleTick(ServerWorld world) {}

    /** nombre de slots d'ENTRÉE en tête d'inventaire (0 = machine purement productrice). */
    protected int inputSlots() { return 0; }

    /** l'item peut-il entrer dans le slot d'entrée {@code slot} ? */
    protected boolean acceptsInput(int slot, ItemStack stack) { return false; }

    // ── état ──────────────────────────────────────────────────────────────
    public int fuel() { return fuel; }
    public boolean working() { return working; }
    public int etaSeconds() { return Math.max(0, timer) / 20; }

    public int addFuel(int charges) {
        int accepted = Math.min(charges, HarborAutomation.FUEL_CAP - fuel);
        if (accepted > 0) { fuel += accepted; markDirty(); }
        return accepted;
    }

    protected void setWorking(boolean value) {
        if (working != value) { working = value; sync(); }
    }

    /** boucle serveur commune : gate 1×/s, gros travail à l'échéance seulement. */
    public void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null || world.getTime() % 20 != 0) return;

        idleTick(world);

        // à sec : filet de fumée FROIDE, « nourris-moi » lisible de loin sans
        // ouvrir la moindre interface.
        if (fuel <= 0 && world.getTime() % 200 == 0) {
            world.spawnParticles(net.minecraft.particle.ParticleTypes.SMOKE,
                    pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                    1, 0.05, 0.02, 0.05, 0.0);
        }

        timer -= 20;
        if (timer > 0) return;
        timer = cycleLen = cycleTicks();
        markDirty();

        if (fuel <= 0) {
            // VEILLEUSE : un cycle utile sur IDLE_SLOWDOWN, au lieu du « return »
            // sec qui rendait les trois machines mortes et muettes sans carburant.
            if (++idleCycles < IDLE_SLOWDOWN) return;
            idleCycles = 0;
        } else {
            idleCycles = 0;
        }
        work(world);
        // garde-fou : work() décrémente le carburant sans savoir s'il tournait en
        // veilleuse ; sans ce clamp, fuel passe négatif et addFuel() dérive.
        if (fuel < 0) fuel = 0;
    }

    // ── inventaire : fusion + débordement au sol ──────────────────────────
    /** fusionne dans les slots de SORTIE ; le surplus tombe sur la machine. */
    protected void insertOrDrop(ServerWorld world, ItemStack stack) {
        for (int i = inputSlots(); i < size() && !stack.isEmpty(); i++) {
            ItemStack cur = items.get(i);
            if (cur.isEmpty()) {
                items.set(i, stack.copy());
                stack.setCount(0);
            } else if (ItemStack.areItemsAndComponentsEqual(cur, stack)) {
                int move = Math.min(cur.getMaxCount() - cur.getCount(), stack.getCount());
                cur.increment(move);
                stack.decrement(move);
            }
        }
        markDirty();
        if (!stack.isEmpty()) {
            ItemScatterer.spawn(world, pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, stack);
        }
    }

    /** y a-t-il la place d'accueillir {@code stack} SANS déborder ? */
    protected boolean hasRoomFor(ItemStack stack) {
        int need = stack.getCount();
        for (int i = inputSlots(); i < size() && need > 0; i++) {
            ItemStack cur = items.get(i);
            if (cur.isEmpty()) return true;
            if (ItemStack.areItemsAndComponentsEqual(cur, stack)) {
                need -= cur.getMaxCount() - cur.getCount();
            }
        }
        return need <= 0;
    }

    /** tous les slots de sortie pleins ? */
    public boolean outputFull() {
        for (int i = inputSlots(); i < size(); i++) {
            ItemStack s = items.get(i);
            if (s.isEmpty() || s.getCount() < s.getMaxCount()) return false;
        }
        return true;
    }

    protected void sync() {
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), 3);
        }
    }

    // ── SidedInventory : entrées par le haut/les côtés, sorties par le bas ─
    @Override public int[] getAvailableSlots(Direction side) {
        if (side == Direction.DOWN) {                       // extraction : sorties
            int n = size() - inputSlots();
            int[] out = new int[n];
            for (int i = 0; i < n; i++) out[i] = inputSlots() + i;
            return out;
        }
        int n = inputSlots();                                // insertion : entrées
        int[] in = new int[n];
        for (int i = 0; i < n; i++) in[i] = i;
        return in;
    }

    @Override public boolean canInsert(int slot, ItemStack stack, Direction dir) {
        return dir != Direction.DOWN && slot < inputSlots() && acceptsInput(slot, stack);
    }

    @Override public boolean canExtract(int slot, ItemStack stack, Direction dir) {
        return dir == Direction.DOWN && slot >= inputSlots();
    }

    @Override public int size() { return items.size(); }
    @Override public boolean isEmpty() {
        for (ItemStack s : items) if (!s.isEmpty()) return false;
        return true;
    }
    @Override public ItemStack getStack(int slot) { return items.get(slot); }
    @Override public ItemStack removeStack(int slot, int amount) {
        ItemStack r = Inventories.splitStack(items, slot, amount);
        if (!r.isEmpty()) markDirty();
        return r;
    }
    @Override public ItemStack removeStack(int slot) { return Inventories.removeStack(items, slot); }
    @Override public void setStack(int slot, ItemStack stack) { items.set(slot, stack); markDirty(); }
    @Override public boolean isValid(int slot, ItemStack stack) {
        return slot < inputSlots() && acceptsInput(slot, stack);
    }
    @Override public boolean canPlayerUse(PlayerEntity player) {
        return world != null && world.getBlockEntity(pos) == this
                && player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64;
    }
    @Override public void clear() { items.clear(); }

    // ── persistance + synchro client ──────────────────────────────────────
    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        Inventories.writeNbt(nbt, items, registries);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("Timer", timer);
        nbt.putInt("IdleCycles", idleCycles);
        nbt.putBoolean("Working", working);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        items.clear();
        Inventories.readNbt(nbt, items, registries);
        fuel = Math.max(0, Math.min(HarborAutomation.FUEL_CAP, nbt.getInt("Fuel")));
        if (nbt.contains("Timer")) timer = Math.max(20, nbt.getInt("Timer"));
        cycleLen = Math.max(cycleLen, timer);   // jamais une barre > 100 %
        idleCycles = Math.max(0, Math.min(IDLE_SLOWDOWN, nbt.getInt("IdleCycles")));
        working = nbt.getBoolean("Working");
    }

    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this);
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup registries) {
        return createNbt(registries);
    }

    // ── ouverture de l'écran (DA métal commune des machines) ──────────────
    @Override
    public net.minecraft.text.Text getDisplayName() {
        return net.minecraft.text.Text.translatable(kind().titleKey());
    }

    @Override
    public MachineKind getScreenOpeningData(net.minecraft.server.network.ServerPlayerEntity player) {
        return kind();
    }

    @Override
    public net.minecraft.screen.ScreenHandler createMenu(
            int syncId, net.minecraft.entity.player.PlayerInventory inv, PlayerEntity player) {
        return new HarborMachineScreenHandler(syncId, inv, this, kind(), props);
    }
}
