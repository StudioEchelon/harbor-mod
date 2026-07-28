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

    // ── bandeau spécifique GRUE (bouton zone + panneau d'état) ───────────
    /** id de bouton « afficher / masquer l'anneau de zone » (ClickButtonC2SPacket). */
    public static final int BTN_ZONE = 0;
    /** hauteur du bouton de zone. */
    public static final int BTN_H = 16;
    /** largeur du bouton de zone. */
    public static final int BTN_W = 96;
    /** hauteur réservée au bandeau bouton (bouton + respiration). */
    private static final int CRANE_HEAD = 30;
    /** hauteur réservée aux 2 lignes d'état sous les slots. */
    private static final int CRANE_INFO = 24;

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
                new ArrayPropertyDelegate(kind.propCount()));
    }

    /** ctor SERVEUR : branché sur le vrai BlockEntity. */
    public HarborMachineScreenHandler(int syncId, PlayerInventory playerInventory, Inventory inventory,
                                      MachineKind kind, PropertyDelegate props) {
        super(HarborMachines.MACHINE_SCREEN_HANDLER, syncId);
        this.kind = kind;
        this.inventory = inventory;
        this.props = props;
        checkSize(inventory, kind.slotCount());
        checkDataCount(props, kind.propCount());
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
    /** la grue tient ses 9 slots sur UNE rangée pleine largeur (9×18 = CONTENT_W). */
    public int outCols() {
        if (kind == MachineKind.CRANE) return 9;
        return Math.max(1, Math.min(kind.outputs(), 8));
    }

    public int outRows() {
        return kind.outputs() == 0 ? 0 : (kind.outputs() + outCols() - 1) / outCols();
    }

    public int inputY() { return ROW_Y; }

    public int barY() {
        // la grue n'a pas d'entrée mais réserve la place du bouton « Zone »
        if (kind == MachineKind.CRANE) return ROW_Y + CRANE_HEAD;
        return kind.inputs() > 0 ? ROW_Y + SLOT + 8 : ROW_Y;
    }

    public int outputY() { return barY() + BAR_H + 10; }

    public int playerInvY() {
        int y = outputY() + outRows() * SLOT + GAP;
        return kind == MachineKind.CRANE ? y + CRANE_INFO : y;
    }

    // ── bandeau grue : géométrie partagée avec l'écran client ────────
    /** coin haut-gauche du bouton « Zone » (coords locales au panneau). */
    public int zoneButtonX() { return PAD; }

    public int zoneButtonY() { return ROW_Y; }

    /** première ligne d'état, sous la rangée de slots. */
    public int infoY() { return outputY() + outRows() * SLOT + 5; }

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

    // ── carburant (grill, purificateur, grue) ────────────────────────
    public boolean hasFuelGauge() { return kind.hasFuelGauge(); }

    /** 0..1 pour la jauge de carburant (0 si machine sans carburant). */
    public float fuelRatio() {
        int max = props.get(3);
        return max <= 0 ? 0f : Math.min(1f, Math.max(0f, props.get(2) / (float) max));
    }

    /** vrai si la machine à carburant est à sec (jauge rouge / état arrêté). */
    public boolean fuelEmpty() { return hasFuelGauge() && props.get(2) <= 0; }

    // ── état GRUE (props 2..7, cf. CraneBlockEntity.props) ───────────
    /** charges de carburant restantes. */
    public int craneFuel() { return props.get(2); }

    /** capacité de la réserve de carburant. */
    public int craneFuelMax() { return Math.max(1, props.get(3)); }

    /** l'anneau de zone est-il affiché dans le monde ? */
    public boolean craneZone() { return props.get(4) != 0; }

    /** débris récupérables repérés au dernier scan. */
    public int craneSeen() { return props.get(5); }

    /** secondes avant la prochaine tentative. */
    public int craneEta() { return props.get(6); }

    /** les 9 slots sont-ils saturés ? */
    public boolean craneFull() { return props.get(7) != 0; }

    /**
     * BOUTON DE L'ÉCRAN (ClickButtonC2SPacket) — seule la grue en a un.
     * Le serveur reste seul juge : il bascule l'état sur le BlockEntity, qui
     * le persiste en NBT et le repousse au client (l'anneau est dessiné par le
     * BER, pas par l'écran).
     */
    @Override
    public boolean onButtonClick(PlayerEntity player, int id) {
        if (id == BTN_ZONE && kind == MachineKind.CRANE
                && inventory instanceof gg.echelon.harbor.block.CraneBlockEntity crane) {
            crane.toggleZone();
            return true;
        }
        return false;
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
            } else if (kind.inputs() > 0) {
                // routage PAR SLOT : le carburant va au slot carburant, jamais
                // dans l'entrée (et inversement) — insertItem ignore canInsert.
                boolean any = false;
                for (int i = 0; i < kind.inputs() && !original.isEmpty(); i++) {
                    if (kind.acceptsAt(i, original) && insertItem(original, i, i + 1, false)) any = true;
                }
                if (!any) return ItemStack.EMPTY;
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
