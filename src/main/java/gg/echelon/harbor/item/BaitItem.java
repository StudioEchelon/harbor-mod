package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Fishing;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.screen.slot.Slot;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ClickType;
import net.minecraft.util.Formatting;

import java.util.List;

/**
 * APPÂT DE PÊCHE — se monte sur une canne d'un <b>clic droit de l'appât sur la
 * canne</b> dans l'inventaire ({@link #onStackClicked} : l'appât est au curseur,
 * la canne dans le slot). Même appât : complète jusqu'à {@link Fishing#BAIT_CAP} ;
 * appât différent : remplace (l'ancien est perdu). Un appât est consommé par
 * prise — cf. {@link Fishing}.
 */
public class BaitItem extends Item {

    private final Fishing.Bait bait;

    public BaitItem(Fishing.Bait bait, Settings settings) {
        super(settings);
        this.bait = bait;
    }

    public Fishing.Bait bait() { return bait; }

    @Override
    public boolean onStackClicked(ItemStack stack, Slot slot, ClickType clickType, PlayerEntity player) {
        if (clickType != ClickType.RIGHT) return false;
        ItemStack target = slot.getStack();
        if (!Fishing.isRod(target)) return false;
        int taken = Fishing.applyBait(target, bait, stack.getCount());
        if (taken <= 0) {
            player.sendMessage(Text.literal("La canne est déjà pleine d'appâts (" +
                    Fishing.BAIT_CAP + " max)").formatted(Formatting.GRAY), true);
            return true;                          // clic géré quand même (pas de swap)
        }
        stack.decrement(taken);
        player.playSound(SoundEvents.ENTITY_FISHING_BOBBER_RETRIEVE, 0.6f, 1.4f);
        return true;
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        String effect = switch (bait) {
            case MUDWORM -> "Ça mord bien plus vite (−40 % d'attente)";
            case SHRIMP -> "Prises rares ×2, trophées +2 %";
            case GLOW -> "Attire les espèces des profondeurs";
            case CHROME -> "+12 % de trésor · 25 % de ne pas être consommé";
            case ROE -> "30 % de prise doublée";
        };
        tooltip.add(Text.literal(effect).formatted(Formatting.AQUA));
        tooltip.add(Text.literal("Clic droit sur une canne pour l'appâter")
                .formatted(Formatting.DARK_GRAY));
    }
}
