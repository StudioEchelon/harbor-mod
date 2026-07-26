package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Species;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;

/**
 * BOCAL-CRÉATURE — le contenu d'une capture. L'espèce vit dans le NBT
 * ({@code Species} = id d'espèce). Vide de sens tout seul ; sa raison d'être est
 * d'être déposé dans un {@link gg.echelon.harbor.block.VivierBlock} (clic droit
 * sur le vivier) ou stocké dans l'aquarium portable en expédition.
 */
public class BocalCreatureItem extends Item {

    public BocalCreatureItem(Settings settings) { super(settings); }

    /** fabrique un bocal plein d'une espèce donnée. */
    public static ItemStack of(Species species) {
        ItemStack stack = new ItemStack(gg.echelon.harbor.HarborRanch.CREATURE_JAR);
        NbtCompound nbt = new NbtCompound();
        nbt.putString("Species", species.id());
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
        return stack;
    }

    /** id d'espèce contenu (chaîne vide si bocal nu). */
    public static String speciesId(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? "" : nc.copyNbt().getString("Species");
    }

    public static Species species(ItemStack stack) { return Species.byId(speciesId(stack)); }

    @Override
    public Text getName(ItemStack stack) {
        Species s = species(stack);
        if (s == null) return super.getName(stack);
        return Text.translatable("item.harbor.creature_jar.filled", Text.translatable(s.nameKey()));
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        Species s = species(stack);
        if (s == null) {
            tooltip.add(Text.translatable("item.harbor.creature_jar.empty_hint").formatted(Formatting.GRAY));
            return;
        }
        tooltip.add(Text.translatable("item.harbor.creature_jar.contains", Text.translatable(s.nameKey()))
                .formatted(Formatting.AQUA));
        tooltip.add(Text.translatable("item.harbor.creature_jar.deposit_hint").formatted(Formatting.DARK_GRAY));
    }
}
