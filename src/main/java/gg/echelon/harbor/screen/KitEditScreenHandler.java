package gg.echelon.harbor.screen;

import gg.echelon.harbor.game.Kits;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;

/**
 * ScreenHandler de l'ÉDITEUR DE KIT (staff). Une grille TAMPON 9×3 (27 cases)
 * que le staff remplit par drag&amp;drop depuis son inventaire ; à
 * l'enregistrement, le serveur recopie les stacks non vides dans le
 * {@code KitDef}. Le tampon n'est PAS un vrai stockage : à la fermeture, tout ce
 * qu'il contient est rendu au joueur (aucune perte d'item).
 *
 * <p>Layout calqué sur {@link HarborChestScreenHandler} pour rester cohérent
 * avec la DA (mêmes constantes SLOT/PAD/GAP, mêmes helpers de dimensions).
 */
public class KitEditScreenHandler extends ScreenHandler {

    /** grille tampon fixe : 9 colonnes × 3 lignes. */
    public static final int COLS = 9;
    public static final int ROWS = 3;

    /** hauteur du bandeau : titre + champs de méta (nom/desc/cooldown/perm) + bouton. */
    public static final int META_H = 108;

    private final Inventory buffer;

    /** méta initiale du kit (renseignée côté client via l'OpenData ; vide côté serveur). */
    public final String initName;
    public final String initDesc;
    public final long initCooldown;
    public final boolean initRequirePerm;

    /** ctor CLIENT (ExtendedScreenHandlerType) : tampon fantôme de 27 cases + méta. */
    public KitEditScreenHandler(int syncId, PlayerInventory playerInventory, KitEditOpenData data) {
        this(syncId, playerInventory, new SimpleInventory(COLS * ROWS),
                data.name(), data.desc(), data.cooldownSec(), data.requirePerm());
    }

    /** ctor SERVEUR : branché sur le tampon pré-rempli avec les items du kit. */
    public KitEditScreenHandler(int syncId, PlayerInventory playerInventory, Inventory buffer) {
        this(syncId, playerInventory, buffer, "", "", 3600, false);
    }

    private KitEditScreenHandler(int syncId, PlayerInventory playerInventory, Inventory buffer,
                                 String initName, String initDesc, long initCooldown, boolean initRequirePerm) {
        super(Kits.KIT_EDIT_HANDLER, syncId);
        this.buffer = buffer;
        this.initName = initName;
        this.initDesc = initDesc;
        this.initCooldown = initCooldown;
        this.initRequirePerm = initRequirePerm;
        checkSize(buffer, COLS * ROWS);
        buffer.onOpen(playerInventory.player);

        // ── grille tampon, centrée sous le bandeau de méta ────────────
        int gridX = HarborChestScreenHandler.PAD;
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                this.addSlot(new Slot(buffer, c + r * COLS,
                        gridX + c * HarborChestScreenHandler.SLOT + 1,
                        META_H + r * HarborChestScreenHandler.SLOT + 1));
            }
        }

        // ── inventaire joueur 9×3 + hotbar sous la grille ─────────────
        int invY = playerInvY();
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                this.addSlot(new Slot(playerInventory, c + r * 9 + 9,
                        HarborChestScreenHandler.PAD + c * HarborChestScreenHandler.SLOT + 1,
                        invY + r * HarborChestScreenHandler.SLOT + 1));
            }
        }
        for (int c = 0; c < 9; c++) {
            this.addSlot(new Slot(playerInventory, c,
                    HarborChestScreenHandler.PAD + c * HarborChestScreenHandler.SLOT + 1,
                    invY + 3 * HarborChestScreenHandler.SLOT + 4 + 1));
        }
    }

    // ── layout partagé avec l'écran client ────────────────────────────
    public int gridWidth() { return COLS * HarborChestScreenHandler.SLOT; }

    public int bgWidth() { return gridWidth() + HarborChestScreenHandler.PAD * 2; }

    public int playerInvY() { return META_H + ROWS * HarborChestScreenHandler.SLOT + HarborChestScreenHandler.GAP; }

    public int bgHeight() { return playerInvY() + 3 * HarborChestScreenHandler.SLOT + 4 + HarborChestScreenHandler.SLOT + 10; }

    /** nombre de cases appartenant au tampon (avant l'inventaire joueur). */
    public int bufferSize() { return COLS * ROWS; }

    public Inventory getBuffer() { return buffer; }

    @Override
    public ItemStack quickMove(PlayerEntity player, int slotIndex) {
        ItemStack moved = ItemStack.EMPTY;
        Slot slot = this.slots.get(slotIndex);
        if (slot != null && slot.hasStack()) {
            ItemStack original = slot.getStack();
            moved = original.copy();
            int bufSize = bufferSize();
            if (slotIndex < bufSize) {
                if (!this.insertItem(original, bufSize, this.slots.size(), true)) return ItemStack.EMPTY;
            } else {
                if (!this.insertItem(original, 0, bufSize, false)) return ItemStack.EMPTY;
            }
            if (original.isEmpty()) slot.setStack(ItemStack.EMPTY);
            else slot.markDirty();
        }
        return moved;
    }

    @Override
    public boolean canUse(PlayerEntity player) { return true; }

    /**
     * À la fermeture : on REND tout le tampon au joueur (drag&amp;drop = simple
     * mise en scène du kit, jamais une consommation d'items). L'enregistrement a
     * déjà recopié le contenu dans le KitDef côté serveur.
     */
    @Override
    public void onClosed(PlayerEntity player) {
        if (!player.getWorld().isClient) {
            for (int i = 0; i < buffer.size(); i++) {
                ItemStack st = buffer.removeStack(i);
                if (!st.isEmpty()) player.getInventory().offerOrDrop(st);
            }
        }
        buffer.onClose(player);
        super.onClosed(player);
    }
}
