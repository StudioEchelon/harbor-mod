package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborChests;
import gg.echelon.harbor.screen.HarborChestOpenData;
import gg.echelon.harbor.screen.HarborChestScreenHandler;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.ChestLidAnimator;
import net.minecraft.block.entity.LidOpenable;
import net.minecraft.block.entity.ViewerCountManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * BlockEntity unique des coffres progressifs : la taille (cols×rows) est lue
 * sur le bloc qui le porte. Persistance NBT via Inventories.write/readNbt,
 * ouverture d'écran via ExtendedScreenHandlerFactory (payload pos+cols+rows).
 */
public class HarborChestBlockEntity extends BlockEntity
        implements Inventory, ExtendedScreenHandlerFactory<HarborChestOpenData>, LidOpenable {

    private final int cols;
    private final int rows;
    /** coffre-minerai : anime le couvercle 3D + joue les sons de coffre. */
    private final boolean oreChest;
    private final DefaultedList<ItemStack> items;

    // ── animation du couvercle (coffres-minerais uniquement) ────────────
    private final ChestLidAnimator lidAnimator = new ChestLidAnimator();
    private final ViewerCountManager stateManager = new ViewerCountManager() {
        @Override
        protected void onContainerOpen(World world, BlockPos pos, BlockState state) {
            world.playSound(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    SoundEvents.BLOCK_CHEST_OPEN, SoundCategory.BLOCKS, 0.5f,
                    world.random.nextFloat() * 0.1f + 0.9f);
        }

        @Override
        protected void onContainerClose(World world, BlockPos pos, BlockState state) {
            world.playSound(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    SoundEvents.BLOCK_CHEST_CLOSE, SoundCategory.BLOCKS, 0.5f,
                    world.random.nextFloat() * 0.1f + 0.9f);
        }

        @Override
        protected void onViewerCountUpdate(World world, BlockPos pos, BlockState state,
                                           int oldCount, int newCount) {
            // event synchronisé 1 = état ouvert/fermé (relayé au BER via onSyncedBlockEvent)
            world.addSyncedBlockEvent(pos, state.getBlock(), 1, newCount);
        }

        @Override
        protected boolean isPlayerViewing(PlayerEntity player) {
            return player.currentScreenHandler instanceof HarborChestScreenHandler h
                    && h.getInventory() == HarborChestBlockEntity.this;
        }
    };

    public HarborChestBlockEntity(BlockPos pos, BlockState state) {
        super(HarborChests.CHEST_BE, pos, state);
        if (state.getBlock() instanceof HarborChestBlock chest) {
            this.cols = chest.cols;
            this.rows = chest.rows;
            this.oreChest = chest.isOreChest();
        } else {
            this.cols = 9;
            this.rows = 6;
            this.oreChest = false;
        }
        this.items = DefaultedList.ofSize(cols * rows, ItemStack.EMPTY);
    }

    // ── animation du couvercle ──────────────────────────────────────────
    /** tick client : fait avancer l'interpolation du couvercle. */
    public static void clientTick(World world, BlockPos pos, BlockState state,
                                  HarborChestBlockEntity be) {
        be.lidAnimator.step();
    }

    @Override
    public boolean onSyncedBlockEvent(int type, int data) {
        if (type == 1) {
            lidAnimator.setOpen(data > 0);
            return true;
        }
        return super.onSyncedBlockEvent(type, data);
    }

    @Override
    public float getAnimationProgress(float tickDelta) {
        return lidAnimator.getProgress(tickDelta);
    }

    @Override
    public void onOpen(PlayerEntity player) {
        if (oreChest && !this.removed && !player.isSpectator()) {
            stateManager.openContainer(player, getWorld(), getPos(), getCachedState());
        }
    }

    @Override
    public void onClose(PlayerEntity player) {
        if (oreChest && !this.removed && !player.isSpectator()) {
            stateManager.closeContainer(player, getWorld(), getPos(), getCachedState());
        }
    }

    /** re-synchronise le compteur de spectateurs (appelé par le tick serveur planifié). */
    public void onScheduledTick() {
        if (oreChest && !this.removed) {
            stateManager.updateViewerCount(getWorld(), getPos(), getCachedState());
        }
    }

    // ── persistance ────────────────────────────────────────────────────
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

    // ── Inventory ──────────────────────────────────────────────────────
    @Override
    public int size() { return items.size(); }

    @Override
    public boolean isEmpty() {
        for (ItemStack stack : items) {
            if (!stack.isEmpty()) return false;
        }
        return true;
    }

    @Override
    public ItemStack getStack(int slot) { return items.get(slot); }

    @Override
    public ItemStack removeStack(int slot, int amount) {
        ItemStack taken = Inventories.splitStack(items, slot, amount);
        if (!taken.isEmpty()) markDirty();
        return taken;
    }

    @Override
    public ItemStack removeStack(int slot) { return Inventories.removeStack(items, slot); }

    @Override
    public void setStack(int slot, ItemStack stack) {
        items.set(slot, stack);
        if (!stack.isEmpty()) stack.capCount(stack.getMaxCount());
        markDirty();
    }

    @Override
    public void clear() { items.clear(); }

    @Override
    public boolean canPlayerUse(PlayerEntity player) {
        return this.world != null && this.world.getBlockEntity(this.pos) == this
                && player.squaredDistanceTo(
                        pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }

    // ── ouverture d'écran ──────────────────────────────────────────────
    @Override
    public HarborChestOpenData getScreenOpeningData(ServerPlayerEntity player) {
        return new HarborChestOpenData(pos, cols, rows);
    }

    @Override
    public Text getDisplayName() {
        return Text.translatable(getCachedState().getBlock().getTranslationKey());
    }

    @Override
    public ScreenHandler createMenu(int syncId, PlayerInventory playerInventory, PlayerEntity player) {
        return new HarborChestScreenHandler(syncId, playerInventory, this, cols, rows);
    }
}
