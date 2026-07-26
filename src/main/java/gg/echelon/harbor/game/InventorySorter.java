package gg.echelon.harbor.game;

import gg.echelon.harbor.network.SortPayload;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Tri serveur des inventaires : fusion des stacks + tri par catégorie puis nom.
 *  Toujours exécuté côté serveur pour éviter toute désync. */
public final class InventorySorter {

    private InventorySorter() {}

    public static void handle(ServerPlayerEntity player, byte target) {
        ScreenHandler handler = player.currentScreenHandler;
        if (handler == null) return;

        List<Slot> container = new ArrayList<>();
        List<Slot> playerMain = new ArrayList<>();
        for (Slot slot : handler.slots) {
            if (!slot.isEnabled()) continue;
            if (slot.inventory == player.getInventory()) {
                // inventaire principal seulement (on ne touche pas à la hotbar 0-8 ni l'armure)
                int idx = slot.getIndex();
                if (idx >= 9 && idx < 36) playerMain.add(slot);
            } else {
                container.add(slot);
            }
        }

        switch (target) {
            case SortPayload.CONTAINER -> sortSlots(container);
            case SortPayload.PLAYER -> sortSlots(playerMain);
            case SortPayload.QUICK_STACK -> quickStack(container, playerMain);
            default -> { return; }
        }
        handler.sendContentUpdates();
    }

    /** Fusionne les stacks identiques puis trie : blocs > items > nourriture > divers, puis nom. */
    private static void sortSlots(List<Slot> slots) {
        if (slots.isEmpty()) return;

        // collecte + fusion
        List<ItemStack> stacks = new ArrayList<>();
        for (Slot slot : slots) {
            ItemStack st = slot.getStack();
            if (st.isEmpty()) continue;
            ItemStack rest = st.copy();
            for (ItemStack existing : stacks) {
                if (rest.isEmpty()) break;
                if (ItemStack.areItemsAndComponentsEqual(existing, rest)) {
                    int move = Math.min(existing.getMaxCount() - existing.getCount(), rest.getCount());
                    if (move > 0) { existing.increment(move); rest.decrement(move); }
                }
            }
            if (!rest.isEmpty()) stacks.add(rest);
        }

        stacks.sort(Comparator
                .comparingInt(InventorySorter::category)
                .thenComparing(st -> st.getName().getString(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Comparator.comparingInt(ItemStack::getCount).reversed()));

        // réécriture des slots (le surplus éventuel ne peut pas exister : même volume)
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            ItemStack st = i < stacks.size() ? stacks.get(i) : ItemStack.EMPTY;
            slot.setStack(st);
            slot.markDirty();
        }
    }

    /** Catégorie de tri : 0 blocs, 1 items, 2 nourriture, 3 divers. */
    private static int category(ItemStack st) {
        if (st.getItem() instanceof BlockItem) return 0;
        if (st.get(DataComponentTypes.FOOD) != null) return 2;
        if (st.isDamageable() || st.getMaxCount() > 1) return 1;   // outils/armes + empilables
        return 3;
    }

    /** Quick-stack : déplace vers le coffre tout item de l'inventaire déjà présent dedans. */
    private static void quickStack(List<Slot> container, List<Slot> playerMain) {
        if (container.isEmpty()) return;
        for (Slot from : playerMain) {
            ItemStack st = from.getStack();
            if (st.isEmpty()) continue;
            // l'item existe-t-il déjà dans le coffre ?
            boolean present = container.stream().anyMatch(s ->
                    ItemStack.areItemsAndComponentsEqual(s.getStack(), st));
            if (!present) continue;
            // fusion dans les stacks existants
            for (Slot to : container) {
                if (st.isEmpty()) break;
                ItemStack dst = to.getStack();
                if (!ItemStack.areItemsAndComponentsEqual(dst, st)) continue;
                int move = Math.min(Math.min(dst.getMaxCount(), to.getMaxItemCount()) - dst.getCount(), st.getCount());
                if (move > 0) { dst.increment(move); st.decrement(move); to.markDirty(); }
            }
            // puis dans les slots vides
            for (Slot to : container) {
                if (st.isEmpty()) break;
                if (!to.getStack().isEmpty() || !to.canInsert(st)) continue;
                int move = Math.min(to.getMaxItemCount(), st.getCount());
                to.setStack(st.split(move));
                to.markDirty();
            }
            from.markDirty();
        }
    }
}
