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

    /** grill : slot 0 = aliment cru, slot 1 = CARBURANT (planches/charbon). */
    GRILL("grill", 2, 1,
            s -> s.contains(net.minecraft.component.DataComponentTypes.FOOD),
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

    /** purificateur : slot 0 = récipient (gourde OU fiole d'eau salée),
     *  slot 1 = CARBURANT (planches/charbon). Le salé y est dessalé. */
    PURIFIER("purifier", 2, 1,
            s -> s.getItem() instanceof CanteenItem
                    || s.isOf(gg.echelon.harbor.HarborNewItems.SALT_WATER_BOTTLE),
            new String[]{"harbor:canteen", "harbor:salt_water_bottle"}),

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
            new String[]{"minecraft:kelp", "harbor:dried_seaweed", "harbor:raw_lanternfish"}),

    /** ALAMBIC — slot 0 : bouteille d'eau, slot 1 : ingrédient, slot 2 :
     *  CARBURANT (poudre de blaze) ; sortie : potion Harbor. Appended À LA
     *  FIN comme VIVIER : ne JAMAIS réordonner. */
    ALEMBIC("alembic", 3, 1,
            s -> isWaterBottle(s) || gg.echelon.harbor.block.AlembicBlockEntity.isIngredient(s)
                    || s.isOf(Items.BLAZE_POWDER),
            new String[]{"minecraft:potion", "harbor:echelonium", "minecraft:blaze_powder"}),

    /** TABLE DE RUNES — slot 0 = équipement, slot 1 = rune. Appended À LA FIN
     *  (même remarque que VIVIER/ALEMBIC : ne jamais réordonner). */
    RUNE_TABLE("rune_table", 2, 0,
            s -> gg.echelon.harbor.game.Runes.isRuneable(s)
                    || s.getItem() instanceof gg.echelon.harbor.item.RuneItem,
            new String[]{}),

    /** GRUE DE RÉCUPÉRATION — 0 entrée, 9 sorties (le butin pêché). L'écran
     *  porte en plus le bouton « Zone ON/OFF » et le panneau d'état (carburant,
     *  mode, prochaine tentative, débris repérés). Appended À LA FIN : le
     *  payload d'ouverture dépend de l'ordinal, ne JAMAIS réordonner. */
    CRANE("crane", 0, 9,
            s -> false,
            new String[]{}),

    /** FOREUSE — 0 entrée, 9 sorties (le minerai remonté), jauge de CHARGES
     *  (planches / bûches / charbon par clic droit sur le bloc). Appended À LA
     *  FIN : le payload d'ouverture dépend de l'ordinal, ne JAMAIS réordonner. */
    DRILL("drill", 0, 9,
            s -> false,
            new String[]{}),

    /** CONCASSEUR — 3 entrées (minerai brut / bloc de minerai), 6 sorties
     *  (poudres ×2), jauge de CHARGES. Appended À LA FIN : ne JAMAIS réordonner. */
    CRUSHER("crusher", 3, 6,
            s -> gg.echelon.harbor.block.CrusherBlockEntity.dustFor(s) != null,
            new String[]{"minecraft:raw_iron", "minecraft:raw_gold", "minecraft:raw_copper"}),

    /** SCIERIE — 1 entrée (réserve de plants pour replanter), 8 sorties (bûches),
     *  jauge de CHARGES. Appended À LA FIN : ne JAMAIS réordonner. */
    SAWMILL("sawmill", 1, 8,
            s -> s.isIn(net.minecraft.registry.tag.ItemTags.SAPLINGS),
            new String[]{"minecraft:oak_sapling", "minecraft:spruce_sapling", "minecraft:birch_sapling"});

    /** une bouteille d'EAU (pas n'importe quelle potion) : seule base de brassage. */
    public static boolean isWaterBottle(ItemStack s) {
        if (!s.isOf(Items.POTION)) return false;
        var pc = s.get(net.minecraft.component.DataComponentTypes.POTION_CONTENTS);
        return pc != null && pc.matches(net.minecraft.potion.Potions.WATER);
    }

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

    /** filtre par slot d'entrée : les creusets réservent le slot 1 au seau vide,
     *  le grill et le purificateur réservent le slot 1 au carburant. */
    public boolean acceptsAt(int index, ItemStack stack) {
        if (this == CRUCIBLE_STONE || this == CRUCIBLE_WOOD) {
            boolean bucket = stack.isOf(Items.BUCKET);
            return index == 1 ? bucket : accepts(stack) && !bucket;
        }
        if (this == ALEMBIC) {
            if (index == 0) return isWaterBottle(stack);
            if (index == 1) return gg.echelon.harbor.block.AlembicBlockEntity.isIngredient(stack);
            return stack.isOf(Items.BLAZE_POWDER);   // slot 2 : carburant
        }
        if (index == fuelSlot()) return isFuel(stack);
        return accepts(stack);
    }

    /** index du slot carburant (façon Raft : planches sous la machine), -1 sinon. */
    public int fuelSlot() {
        if (this == GRILL || this == PURIFIER) return 1;
        if (this == ALEMBIC) return 2;
        return -1;
    }

    /** carburant « Raft » : planches (1 unité) ou charbon (×4). */
    public static boolean isFuel(ItemStack stack) {
        return !stack.isEmpty() && (stack.isIn(net.minecraft.registry.tag.ItemTags.PLANKS)
                || stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL));
    }

    /** durée de travail apportée par UNE unité de ce carburant (ticks). */
    public static int fuelTicks(ItemStack stack) {
        if (stack.isIn(net.minecraft.registry.tag.ItemTags.PLANKS)) return 600;      // 30 s de travail
        if (stack.isOf(Items.COAL) || stack.isOf(Items.CHARCOAL)) return 2400;       // ×4
        return 0;
    }

    /**
     * Taille du PropertyDelegate de cette machine — la seule donnée poussée au
     * client pendant que l'écran est ouvert. 4 par défaut
     * ({progress, max, fuel, fuelMax}) ; la grue en demande 8 (voir
     * {@code CraneBlockEntity} : zone, débris repérés, ETA, inventaire plein).
     * Client et serveur DOIVENT annoncer la même taille, sinon la synchro des
     * propriétés déborde du tableau côté client.
     */
    public int propCount() { return this == CRANE ? 8 : 4; }

    /** machine à CHARGES (foreuse-famille) : le carburant se verse par clic droit
     *  sur le bloc, pas dans un slot — la jauge vit sans slot carburant. */
    public boolean chargeFuel() { return this == DRILL || this == CRUSHER || this == SAWMILL; }

    /** la jauge ambrée de carburant est-elle pertinente pour cette machine ? */
    public boolean hasFuelGauge() { return fuelSlot() >= 0 || this == CRANE || chargeFuel(); }

    /** ids d'items proposés en fantôme dans le slot d'entrée vide. */
    public String[] hints() { return hints; }

    public String titleKey() { return "harbor.machine." + id + ".title"; }

    public String helpKey() { return "harbor.machine." + id + ".help"; }

    public String progressKey() { return "harbor.machine." + id + ".progress"; }
}
