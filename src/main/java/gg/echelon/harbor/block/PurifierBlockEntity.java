package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.HarborNewItems;
import gg.echelon.harbor.item.CanteenItem;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

/**
 * PURIFICATEUR D'EAU — LA machine de Raft, et le seul endroit où l'eau salée
 * redevient potable. Slot 0 : récipient à traiter, slot 1 : CARBURANT
 * (planches, ou charbon ×4), slot 2 : sortie.
 *
 * <h2>Les trois états, toujours lisibles</h2>
 * <ol>
 *   <li><b>SALÉE</b> : quelque chose de salé attend en entrée (fiole d'eau
 *       salée ou gourde salée) → {@link #desalting()} est vrai ;</li>
 *   <li><b>EN COURS</b> : le feu brûle, la barre {@link #progress()} monte
 *       ({@link #CYCLE} ticks = 30 s par charge), bulles + vapeur visibles
 *       depuis l'extérieur ;</li>
 *   <li><b>PURE</b> : la charge tombe (sifflement de bouilloire) — elle
 *       dessale d'abord ce qui attend en entrée, sinon elle s'ajoute à la
 *       réserve {@link #charges} (3 max) où on vient puiser.</li>
 * </ol>
 * Sans carburant : plus de bulles, jauge à sec, et la machine le dit quand on
 * clique dessus.
 */
public class PurifierBlockEntity extends MachineBlockEntity {

    /** durée d'un cycle de distillation (ticks). */
    public static final int CYCLE = 600;
    /** réserve d'eau douce prête à puiser. */
    public static final int MAX_CHARGES = 3;

    public int charges = 0;
    private int distill = 0;
    private int fuel = 0;      // ticks de feu restants
    private int fuelMax = 0;   // taille de la dernière recharge (jauge)

    public PurifierBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.PURIFIER_BE, pos, state, MachineKind.PURIFIER.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.PURIFIER; }
    @Override public int progress() { return distill; }
    @Override public int progressMax() { return CYCLE; }
    @Override public int fuelTicks() { return fuel; }
    @Override public int fuelTicksMax() { return Math.max(fuelMax, 1); }

    public int pct() { return distill * 100 / CYCLE; }
    public boolean lit() { return fuel > 0; }

    /** y a-t-il de l'eau SALÉE en attente de dessalement en entrée ? */
    public boolean desalting() { return isSalty(input(0)); }

    /** un stack est-il de l'eau salée traitable (fiole ou gourde) ? */
    public static boolean isSalty(ItemStack s) {
        if (s.isEmpty()) return false;
        if (s.isOf(HarborNewItems.SALT_WATER_BOTTLE)) return true;
        return s.getItem() instanceof CanteenItem && CanteenItem.isSalt(s);
    }

    /** croque une unité du slot carburant si le feu est éteint. */
    private void reloadFuel() {
        if (fuel > 0) return;
        ItemStack f = input(1);
        int ticks = MachineKind.fuelTicks(f);
        if (ticks <= 0) return;
        f.decrement(1);
        fuel = ticks;
        fuelMax = ticks;
        markDirty();
        ServerWorld world = (ServerWorld) getWorld();
        if (world != null) {
            world.playSound(null, pos, SoundEvents.ITEM_FLINTANDSTEEL_USE, SoundCategory.BLOCKS, 0.6f, 1.2f);
        }
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;

        // le feu tourne tant qu'il reste de la place en réserve OU qu'il y a du
        // salé à traiter (sinon la machine ne servirait à rien une fois pleine)
        if (charges < MAX_CHARGES || desalting()) {
            reloadFuel();
            if (fuel > 0) {
                fuel--;
                distill++;
                if (distill >= CYCLE) {
                    distill = 0;
                    finishCycle(world);
                }
                // bulles cadencées : on VOIT que ça distille, sans ouvrir l'écran
                if (distill % 40 == 0) {
                    world.spawnParticles(ParticleTypes.BUBBLE_POP,
                            pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 3, 0.18, 0.05, 0.18, 0.01);
                    world.spawnParticles(ParticleTypes.FALLING_WATER,
                            pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 2, 0.2, 0.05, 0.2, 0);
                }
                if (distill % 200 == 0) {
                    world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                            pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 1, 0.05, 0.05, 0.05, 0.01);
                }
            } else if (world.getTime() % 200 == 0) {
                // à sec : un filet de fumée froide, état lisible de loin
                world.spawnParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.05, 0.02, 0.05, 0.0);
            }
        }

        // remplissage automatique du récipient posé en entrée (1 passe/s)
        if (world.getTime() % 20 != 0) return;
        ItemStack in = input(0);
        if (!(in.getItem() instanceof CanteenItem canteen) || in.getCount() != 1) return;
        if (CanteenItem.isSalt(in)) return;          // c'est au cycle de la dessaler
        if (canteen.isFull(in)) {
            if (canAcceptOutput(in)) {
                insertOutput(in.copy());
                setStack(0, ItemStack.EMPTY);
            }
            return;
        }
        if (charges <= 0) return;
        canteen.fill(in);
        charges--;
        markDirty();
        world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1f, 1.1f);
    }

    /**
     * fin de cycle : PRIORITÉ au dessalement (c'est le service que le joueur
     * attend), sinon la charge part en réserve.
     */
    private void finishCycle(ServerWorld world) {
        boolean desalted = desalt();
        if (!desalted && charges < MAX_CHARGES) charges++;
        markDirty();
        // le sifflement doux de la bouilloire : quelque chose est prêt
        world.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_FLUTE.value(),
                SoundCategory.BLOCKS, 0.7f, desalted ? 1.9f : 1.6f);
        world.spawnParticles(ParticleTypes.CLOUD,
                pos.getX() + 0.5, pos.getY() + 1.15, pos.getZ() + 0.5, 6, 0.15, 0.1, 0.15, 0.02);
    }

    /** convertit UNE unité d'eau salée de l'entrée en eau douce. */
    private boolean desalt() {
        ItemStack in = input(0);
        if (in.isEmpty()) return false;

        // fiole d'eau salée → fiole d'eau douce en sortie
        if (in.isOf(HarborNewItems.SALT_WATER_BOTTLE)) {
            ItemStack pure = new ItemStack(HarborNewItems.FRESH_WATER_BOTTLE);
            if (!canAcceptOutput(pure)) return false;   // sortie pleine : on attend
            in.decrement(1);
            insertOutput(pure);
            return true;
        }

        // gourde salée → même gourde, contenu dessalé, poussée en sortie
        if (in.getItem() instanceof CanteenItem canteen && CanteenItem.isSalt(in)) {
            canteen.desalt(in);
            if (canAcceptOutput(in)) {
                insertOutput(in.copy());
                setStack(0, ItemStack.EMPTY);
            }
            return true;
        }
        return false;
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Charges", charges);
        nbt.putInt("Progress", distill);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("FuelMax", fuelMax);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        charges = nbt.getInt("Charges");
        distill = nbt.getInt("Progress");
        fuel = nbt.getInt("Fuel");
        fuelMax = nbt.getInt("FuelMax");
        // MIGRATION : avant le carburant, le slot 1 était la SORTIE (gourde
        // pleine). Si une gourde y traîne, on la pousse vers la vraie sortie.
        ItemStack legacy = getItems().get(1);
        if (!legacy.isEmpty() && !MachineKind.isFuel(legacy) && getItems().get(2).isEmpty()) {
            getItems().set(2, legacy);
            getItems().set(1, ItemStack.EMPTY);
        }
    }
}
