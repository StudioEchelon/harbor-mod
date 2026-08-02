package gg.echelon.harbor.screen;

import gg.echelon.harbor.HarborChests;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;

/**
 * ScreenHandler unique des coffres progressifs : la grille cols×rows est
 * paramétrée à l'ouverture (payload {@link HarborChestOpenData}). Slots du
 * coffre en haut, inventaire joueur 9×3 + hotbar en dessous, tout positionné
 * dynamiquement — les mêmes constantes servent au layout de l'écran client.
 */
public class HarborChestScreenHandler extends ScreenHandler {

    /** pas d'une case (16 px d'item + 2 px de maille). */
    public static final int SLOT = 18;
    /** marge intérieure du panneau. */
    public static final int PAD = 12;
    /**
     * bandeau du titre au-dessus de la grille. 34 et non 24 : depuis le passage
     * à la DA métal, le mot-symbole Harbor plonge de sa demi-hauteur DANS le
     * cadre — le titre du palier doit tomber SOUS ce plongeon, pas dessous
     * lui. Toutes les positions de slot en dérivent, donc une seule valeur à
     * bouger.
     */
    public static final int TITLE_H = 34;
    /** respiration entre le coffre et l'inventaire joueur. */
    public static final int GAP = 10;

    public final int cols;
    public final int rows;
    private final Inventory inventory;

    /** ctor CLIENT (ExtendedScreenHandlerType) : inventaire fantôme de la bonne taille. */
    public HarborChestScreenHandler(int syncId, PlayerInventory playerInventory, HarborChestOpenData data) {
        this(syncId, playerInventory, new SimpleInventory(data.cols() * data.rows()),
                data.cols(), data.rows());
    }

    /** ctor SERVEUR : branché sur le vrai BlockEntity. */
    public HarborChestScreenHandler(int syncId, PlayerInventory playerInventory, Inventory inventory,
                                    int cols, int rows) {
        super(HarborChests.CHEST_SCREEN_HANDLER, syncId);
        this.cols = cols;
        this.rows = rows;
        this.inventory = inventory;
        checkSize(inventory, cols * rows);
        inventory.onOpen(playerInventory.player);

        // ── grille du coffre, centrée dans le panneau ─────────────────
        int gridX = PAD + (gridWidth() - cols * SLOT) / 2;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                this.addSlot(new Slot(inventory, c + r * cols,
                        gridX + c * SLOT + 1, TITLE_H + r * SLOT + 1));
            }
        }

        // ── inventaire joueur 9×3 + hotbar, centrés sous le coffre ────
        int invX = PAD + (gridWidth() - 9 * SLOT) / 2;
        int invY = playerInvY();
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                this.addSlot(new Slot(playerInventory, c + r * 9 + 9,
                        invX + c * SLOT + 1, invY + r * SLOT + 1));
            }
        }
        for (int c = 0; c < 9; c++) {
            this.addSlot(new Slot(playerInventory, c,
                    invX + c * SLOT + 1, invY + 3 * SLOT + 4 + 1));
        }
    }

    // ── layout partagé avec l'écran client ────────────────────────────
    /** largeur utile : la grille du coffre, jamais moins que les 9 colonnes joueur. */
    public int gridWidth() { return Math.max(cols, 9) * SLOT; }

    public int bgWidth() { return gridWidth() + PAD * 2; }

    public int playerInvY() { return TITLE_H + rows * SLOT + GAP; }

    public int bgHeight() { return playerInvY() + 3 * SLOT + 4 + SLOT + 10; }

    /** nombre de slots appartenant au coffre (avant l'inventaire joueur). */
    public int chestSize() { return cols * rows; }

    /** inventaire adossé (BlockEntity côté serveur) — utilisé par l'anim du couvercle. */
    public Inventory getInventory() { return inventory; }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slotIndex) {
        ItemStack moved = ItemStack.EMPTY;
        Slot slot = this.slots.get(slotIndex);
        if (slot != null && slot.hasStack()) {
            ItemStack original = slot.getStack();
            moved = original.copy();
            int chestSize = chestSize();
            if (slotIndex < chestSize) {
                // coffre → inventaire joueur
                if (!this.insertItem(original, chestSize, this.slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                // inventaire joueur → coffre
                if (!this.insertItem(original, 0, chestSize, false)) {
                    return ItemStack.EMPTY;
                }
            }
            if (original.isEmpty()) slot.setStack(ItemStack.EMPTY);
            else slot.markDirty();
        }
        return moved;
    }

    @Override
    public boolean canUse(PlayerEntity player) {
        return this.inventory.canPlayerUse(player);
    }

    @Override
    public void onClosed(PlayerEntity player) {
        super.onClosed(player);
        this.inventory.onClose(player);
    }
}
