package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Runes;
import net.minecraft.item.Item;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.text.Text;
import net.minecraft.item.ItemStack;

import java.util.List;
import java.util.function.Consumer;

/** Une des 20 runes — item simple, l'effet réel est appliqué À la table de runes
 *  (voir {@link gg.echelon.harbor.block.RuneTableBlockEntity}) et lu par {@link Runes}. */
public class RuneItem extends Item {

    public final Runes.RuneEffect effect;

    public RuneItem(Runes.RuneEffect effect, Settings settings) {
        super(settings);
        this.effect = effect;
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        tooltip.add(Text.literal("§7" + rarityLabel() + " §8· §7catégorie : " + catLabel()));
        tooltip.add(Text.literal("§f" + Runes.describeEffect(effect)));
        tooltip.add(Text.literal("§8Appliquer à la table de runes : §6" + effect.applyCost + "⛃"));
    }

    private String rarityLabel() {
        return switch (effect.rarity) {
            case COMMUN -> "§fCommune";
            case PEU_COMMUN -> "§aPeu commune";
            case RARE -> "§d§lRare";
        };
    }

    private String catLabel() {
        return switch (effect.cat) {
            case COMBAT -> "Combat";
            case UTILITY -> "Utilitaire";
            case DEFENSE -> "Défense";
            case RARE -> "Spéciale";
        };
    }
}
