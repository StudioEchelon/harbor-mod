package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAutomation;
import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * CONCASSEUR — le doubleur de minerai du mod. Un minerai brut (ou le bloc de
 * minerai lui-même) devient DEUX poudres ; chaque poudre refond en un lingot
 * au four → rendement ×2 sur le fer, l'or et le cuivre.
 *
 * <ul>
 *   <li>cadence : 1 broyage / 6 s, 1 charge de carburant par broyage ;</li>
 *   <li>3 slots d'ENTRÉE (0–2, insertion hopper par le haut et les côtés,
 *       filtrée : seuls les items broyables entrent) ;</li>
 *   <li>6 slots de SORTIE (3–8, extraction hopper par le bas) ;</li>
 *   <li>rien n'est consommé s'il n'y a pas la place de ranger les 2 poudres.</li>
 * </ul>
 */
public class CrusherBlockEntity extends AutoMachineBlockEntity {

    public static final int INPUTS = 3;
    public static final int SLOTS = 9;
    /** 1 broyage toutes les 6 s. */
    public static final int CYCLE_TICKS = 120;
    /** quantité de poudre par minerai broyé. */
    public static final int YIELD = 2;

    /** table de broyage : entrée → poudre produite (× {@link #YIELD}). */
    private static final Map<Item, Item> RECIPES = new HashMap<>();

    /** (re)construit la table au premier accès — les poudres n'existent qu'après init(). */
    private static void ensureRecipes() {
        if (!RECIPES.isEmpty()) return;
        Item iron = HarborAutomation.IRON_DUST;
        Item gold = HarborAutomation.GOLD_DUST;
        Item copper = HarborAutomation.COPPER_DUST;
        if (iron == null || gold == null || copper == null) return;
        RECIPES.put(Items.RAW_IRON, iron);
        RECIPES.put(Items.IRON_ORE, iron);
        RECIPES.put(Items.DEEPSLATE_IRON_ORE, iron);
        RECIPES.put(Items.RAW_GOLD, gold);
        RECIPES.put(Items.GOLD_ORE, gold);
        RECIPES.put(Items.DEEPSLATE_GOLD_ORE, gold);
        RECIPES.put(Items.NETHER_GOLD_ORE, gold);
        RECIPES.put(Items.RAW_COPPER, copper);
        RECIPES.put(Items.COPPER_ORE, copper);
        RECIPES.put(Items.DEEPSLATE_COPPER_ORE, copper);
    }

    /** poudre produite par cet item, ou {@code null} s'il n'est pas broyable. */
    public static Item dustFor(ItemStack stack) {
        if (stack.isEmpty()) return null;
        ensureRecipes();
        return RECIPES.get(stack.getItem());
    }

    public CrusherBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAutomation.CRUSHER_BE, pos, state, SLOTS);
    }

    @Override public gg.echelon.harbor.screen.MachineKind kind() {
        return gg.echelon.harbor.screen.MachineKind.CRUSHER;
    }

    @Override protected int cycleTicks() { return CYCLE_TICKS; }
    @Override protected int inputSlots() { return INPUTS; }
    @Override protected boolean acceptsInput(int slot, ItemStack stack) { return dustFor(stack) != null; }

    /** état lisible en sneak. */
    public String status() {
        if (outputFull()) return "§csorties pleines";
        if (fuel <= 0)    return (hasWork() ? "§eveilleuse " : "§eveilleuse §7(vide) ")
                + "§8(1 broyage sur " + IDLE_SLOWDOWN
                + " — planches / bûches / charbon = plein régime)";
        return hasWork() ? "§fbroyage en cours" : "§7en attente de minerai";
    }

    private boolean hasWork() {
        for (int i = 0; i < INPUTS; i++) if (dustFor(items.get(i)) != null) return true;
        return false;
    }

    @Override
    protected void idleTick(ServerWorld world) {
        // en veilleuse le concasseur broie toujours (1 cycle sur IDLE_SLOWDOWN) :
        // les rouleaux doivent tourner, sinon le bloc se lit comme cassé.
        boolean able = hasWork() && !outputFull();
        setWorking(able);
        if (able && world.getTime() % 40 == 0) {
            world.playSound(null, pos, SoundEvents.BLOCK_GRINDSTONE_USE,
                    SoundCategory.BLOCKS, 0.5f, 0.6f);
        }
    }

    @Override
    protected boolean work(ServerWorld world) {
        for (int i = 0; i < INPUTS; i++) {
            ItemStack in = items.get(i);
            Item dust = dustFor(in);
            if (dust == null) continue;

            ItemStack out = new ItemStack(dust, YIELD);
            if (!hasRoomFor(out)) { setWorking(false); return false; }   // rien n'est perdu

            in.decrement(1);
            if (in.isEmpty()) items.set(i, ItemStack.EMPTY);
            insertOrDrop(world, out);
            fuel--;
            markDirty();

            world.spawnParticles(ParticleTypes.CRIT,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 10, 0.25, 0.1, 0.25, 0.05);
            world.spawnParticles(ParticleTypes.SMOKE,
                    pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 4, 0.2, 0.05, 0.2, 0.01);
            world.playSound(null, pos, SoundEvents.BLOCK_ANVIL_LAND,
                    SoundCategory.BLOCKS, 0.4f, 1.6f);
            setWorking(true);
            return true;
        }
        setWorking(false);
        return false;
    }
}
