package gg.echelon.harbor.screen;

import gg.echelon.harbor.HarborMachines;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ArrayPropertyDelegate;
import net.minecraft.screen.PropertyDelegate;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;

/**
 * ScreenHandler GÉNÉRIQUE des machines Harbor (grill, tamis, creuset, compost,
 * purificateur, récupérateur, filet, collecteur, bac de culture).
 *
 * Un seul handler paramétré par un {@link MachineKind} : n entrées filtrées,
 * m sorties en lecture seule, un PropertyDelegate {progress, max} pour la
 * barre. Le layout est calculé ici et RÉUTILISÉ par l'écran client — une seule
 * source de vérité pour les coordonnées.
 *
 * Toute la transformation reste dans le BlockEntity, côté serveur.
 */
public class HarborMachineScreenHandler extends ScreenHandler {

    public static final int SLOT = 18;
    public static final int PAD = 12;
    public static final int CONTENT_W = 9 * SLOT;   // 162
    public static final int TITLE_Y = 8;
    public static final int HELP_Y = 24;
    public static final int ROW_Y = 42;             // 1re rangée utile
    public static final int BAR_H = 9;
    public static final int GAP = 12;

    public final MachineKind kind;
    private final Inventory inventory;
    private final PropertyDelegate props;

    /** slot de sortie : on peut prendre, jamais poser. */
    private static class OutputSlot extends Slot {
        OutputSlot(Inventory inv, int index, int x, int y) { super(inv, index, x, y); }
        @Override public boolean canInsert(ItemStack stack) { return false; }
    }

    /** slot d'entrée : filtré par le MachineKind (état « invalide » lisible). */
    private static class InputSlot extends Slot {
        private final MachineKind kind;
        private final int machineIndex;
        InputSlot(Inventory inv, int index, int x, int y, MachineKind kind) {
            super(inv, index, x, y);
            this.kind = kind;
            this.machineIndex = index;
        }
        @Override public boolean canInsert(ItemStack stack) {
            return !stack.isEmpty() && kind.acceptsAt(machineIndex, stack);
        }
    }

    /** ctor CLIENT : inventaire fantôme de la bonne taille. */
    public HarborMachineScreenHandler(int syncId, PlayerInventory playerInventory, MachineKind kind) {
        this(syncId, playerInventory, new SimpleInventory(kind.slotCount()), kind,
                new ArrayPropertyDelegate(2));
    }

    /** ctor SERVEUR : branché sur le vrai BlockEntity. */
    public HarborMachineScreenHandler(int syncId, PlayerInventory playerInventory, Inventory inventory,
                                      MachineKind kind, PropertyDelegate props) {
        super(HarborMachines.MACHINE_SCREEN_HANDLER, syncId);
        this.kind = kind;
        this.inventory = inventory;
        this.props = props;
        checkSize(inventory, kind.slotCount());
        checkDataCount(props, 2);
        inventory.onOpen(playerInventory.player);

        // ── entrées, centrées ────────────────────────────────────────
        int inX = PAD + (CONTENT_W - kind.inputs() * SLOT) / 2;
        for (int i = 0; i < kind.inputs(); i++) {
            addSlot(new InputSlot(inventory, i, inX + i * SLOT + 1, inputY() + 1, kind));
        }

        // ── sorties, grille centrée ──────────────────────────────────
        int cols = outCols();
        int outX = PAD + (CONTENT_W - cols * SLOT) / 2;
        for (int j = 0; j < kind.outputs(); j++) {
            addSlot(new OutputSlot(inventory, kind.inputs() + j,
                    outX + (j % cols) * SLOT + 1, outputY() + (j / cols) * SLOT + 1));
        }

        // ── inventaire joueur 9×3 + hotbar ───────────────────────────
        int invX = PAD;
        int invY = playerInvY();
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                addSlot(new Slot(playerInventory, c + r * 9 + 9, invX + c * SLOT + 1, invY + r * SLOT + 1));
            }
        }
        for (int c = 0; c < 9; c++) {
            addSlot(new Slot(playerInventory, c, invX + c * SLOT + 1, invY + 3 * SLOT + 4 + 1));
        }

        addProperties(props);
    }

    // ── layout partagé avec l'écran client ───────────────────────────
    public int outCols() { return Math.max(1, Math.min(kind.outputs(), 8)); }

    public int outRows() {
        return kind.outputs() == 0 ? 0 : (kind.outputs() + outCols() - 1) / outCols();
    }

    public int inputY() { return ROW_Y; }

    public int barY() { return kind.inputs() > 0 ? ROW_Y + SLOT + 8 : ROW_Y; }

    public int outputY() { return barY() + BAR_H + 10; }

    public int playerInvY() { return outputY() + outRows() * SLOT + GAP; }

    public int bgWidth() { return CONTENT_W + PAD * 2; }

    public int bgHeight() { return playerInvY() + 3 * SLOT + 4 + SLOT + 10; }

    public int machineSize() { return kind.slotCount(); }

    // ── progression (synchronisée par le PropertyDelegate) ───────────
    public int progress() { return props.get(0); }

    public int progressMax() { return Math.max(1, props.get(1)); }

    /** 0..1 pour la barre. */
    public float progressRatio() {
        return Math.min(1f, Math.max(0f, progress() / (float) progressMax()));
    }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slotIndex) {
        ItemStack moved = ItemStack.EMPTY;
        Slot slot = this.slots.get(slotIndex);
        if (slot != null && slot.hasStack()) {
            ItemStack original = slot.getStack();
            moved = original.copy();
            int size = machineSize();
            if (slotIndex < size) {
                if (!insertItem(original, size, this.slots.size(), true)) return ItemStack.EMPTY;
                slot.onQuickTransfer(original, moved);
            } else if (kind.inputs() > 0 && kind.accepts(original)) {
                if (!insertItem(original, 0, kind.inputs(), false)) return ItemStack.EMPTY;
            } else {
                return ItemStack.EMPTY;
            }
            if (original.isEmpty()) slot.setStack(ItemStack.EMPTY);
            else slot.markDirty();
        }
        return moved;
    }

    @Override
    public boolean canUse(PlayerEntity player) { return inventory.canPlayerUse(player); }

    @Override
    public void onClosed(PlayerEntity player) {
        super.onClosed(player);
        inventory.onClose(player);
    }
}
