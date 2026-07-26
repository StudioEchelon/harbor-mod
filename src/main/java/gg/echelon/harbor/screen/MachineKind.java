package gg.echelon.harbor.screen;

import gg.echelon.harbor.HarborExNihilo;
import gg.echelon.harbor.block.CompostBarrelBlock;
import gg.echelon.harbor.item.CanteenItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;

import java.util.function.Predicate;

/**
 * Catalogue des machines Harbor à interface. Une entrée décrit TOUT ce dont
 * l'écran a besoin : nombre de slots d'entrée/sortie, filtre d'entrée, items
 * « fantômes » d'aide (ce qu'on peut mettre dedans) et clés de lang.
 *
 * L'ordinal voyage dans le payload d'ouverture → ne JAMAIS réordonner sans
 * penser aux écrans déjà ouverts (aucune persistance, donc sans risque en NBT).
 */
public enum MachineKind {

    GRILL("grill", 1, 1,
            s -> true,
            new String[]{"minecraft:beef", "minecraft:cod", "minecraft:potato"}),

    SIEVE("sieve", 1, 4,
            s -> HarborExNihilo.siftable(s.getItem()),
            new String[]{"minecraft:dirt", "minecraft:gravel", "minecraft:sand",
                    "minecraft:soul_sand", "harbor:dust"}),

    /** creuset de pierre : cobble/deepslate + seau vide → lave. */
    CRUCIBLE_STONE("crucible_stone", 2, 1,
            s -> s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE) || s.isOf(Items.BUCKET),
            new String[]{"minecraft:cobblestone", "minecraft:cobbled_deepslate", "minecraft:bucket"}),

    /** creuset de bois : feuilles/pousses + seau vide → eau. */
    CRUCIBLE_WOOD("crucible_wood", 2, 1,
            s -> s.isIn(net.minecraft.registry.tag.ItemTags.LEAVES)
                    || s.isIn(net.minecraft.registry.tag.ItemTags.SAPLINGS)
                    || s.isOf(Items.BUCKET),
            new String[]{"minecraft:oak_leaves", "minecraft:oak_sapling", "minecraft:bucket"}),

    COMPOST("compost_barrel", 1, 1,
            CompostBarrelBlock::compostable,
            new String[]{"minecraft:kelp", "minecraft:wheat_seeds", "minecraft:rotten_flesh"}),

    RAIN_COLLECTOR("rain_collector", 1, 1,
            s -> s.getItem() instanceof CanteenItem,
            new String[]{}),

    PURIFIER("purifier", 1, 1,
            s -> s.getItem() instanceof CanteenItem,
            new String[]{}),

    FISHING_NET("fishing_net", 0, 4,
            s -> false,
            new String[]{}),

    COLLECTOR("collector", 0, 24,
            s -> false,
            new String[]{}),

    /** VIVIER (ranch) — 1 slot nourriture (nourriture préférée d'une espèce) +
     *  4 slots plorts. Appended À LA FIN : le payload d'ouverture dépend de
     *  l'ordinal, ne JAMAIS réordonner. */
    VIVIER("vivier", 1, 4,
            s -> gg.echelon.harbor.game.Species.isAnyFeed(s.getItem()),
            new String[]{"minecraft:kelp", "harbor:dried_seaweed", "harbor:raw_lanternfish"});

    public static final PacketCodec<RegistryByteBuf, MachineKind> PACKET_CODEC =
            PacketCodecs.VAR_INT.xmap(i -> values()[i], MachineKind::ordinal).cast();

    private final String id;
    private final int inputs;
    private final int outputs;
    private final Predicate<ItemStack> filter;
    private final String[] hints;

    MachineKind(String id, int inputs, int outputs, Predicate<ItemStack> filter, String[] hints) {
        this.id = id;
        this.inputs = inputs;
        this.outputs = outputs;
        this.filter = filter;
        this.hints = hints;
    }

    public String id() { return id; }

    public int inputs() { return inputs; }

    public int outputs() { return outputs; }

    public int slotCount() { return inputs + outputs; }

    /** les entrées d'un creuset acceptent aussi un seau (slot 1) — filtre large,
     *  le BlockEntity tranche. */
    public boolean accepts(ItemStack stack) {
        return !stack.isEmpty() && filter.test(stack);
    }

    /** filtre par slot d'entrée : les creusets réservent le slot 1 au seau vide. */
    public boolean acceptsAt(int index, ItemStack stack) {
        if (this == CRUCIBLE_STONE || this == CRUCIBLE_WOOD) {
            boolean bucket = stack.isOf(Items.BUCKET);
            return index == 1 ? bucket : accepts(stack) && !bucket;
        }
        return accepts(stack);
    }

    /** ids d'items proposés en fantôme dans le slot d'entrée vide. */
    public String[] hints() { return hints; }

    public String titleKey() { return "harbor.machine." + id + ".title"; }

    public String helpKey() { return "harbor.machine." + id + ".help"; }

    public String progressKey() { return "harbor.machine." + id + ".progress"; }
}
