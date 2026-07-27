package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborBlocks;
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
 * PURIFICATEUR D'EAU — LA machine de Raft. Slot 0 : gourde à remplir,
 * slot 1 : CARBURANT (planches, ou charbon ×4), slot 2 : gourde pleine.
 * Distillation d'origine conservée (600 ticks = 30 s la charge, 3 en réserve),
 * mais elle ne travaille plus QUE si le feu est nourri : sans carburant, la
 * machine s'arrête (plus de bulles, jauge à sec). Sifflement doux à chaque
 * charge prête.
 */
public class PurifierBlockEntity extends MachineBlockEntity {

    public int charges = 0;
    private int distill = 0;
    private int fuel = 0;      // ticks de feu restants
    private int fuelMax = 0;   // taille de la dernière recharge (jauge)

    public PurifierBlockEntity(BlockPos pos, BlockState state) {
        super(HarborBlocks.PURIFIER_BE, pos, state, MachineKind.PURIFIER.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.PURIFIER; }
    @Override public int progress() { return distill; }
    @Override public int progressMax() { return 600; }
    @Override public int fuelTicks() { return fuel; }
    @Override public int fuelTicksMax() { return Math.max(fuelMax, 1); }

    public int pct() { return distill * 100 / 600; }
    public boolean lit() { return fuel > 0; }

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

        if (charges < 3) {
            reloadFuel();
            if (fuel > 0) {
                fuel--;
                distill++;
                if (distill >= 600) {
                    distill = 0;
                    charges++;
                    markDirty();
                    // le sifflement doux de la bouilloire : une charge est prête
                    world.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_FLUTE.value(),
                            SoundCategory.BLOCKS, 0.7f, 1.6f);
                    world.spawnParticles(ParticleTypes.CLOUD,
                            pos.getX() + 0.5, pos.getY() + 1.15, pos.getZ() + 0.5, 6, 0.15, 0.1, 0.15, 0.02);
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
            } else if (distill > 0 && world.getTime() % 200 == 0) {
                // à sec en plein cycle : un filet de fumée froide, état lisible
                world.spawnParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.05, 0.02, 0.05, 0.0);
            }
        }

        // remplissage automatique du récipient posé en entrée (1 passe/s)
        if (world.getTime() % 20 != 0) return;
        ItemStack in = input(0);
        if (!(in.getItem() instanceof CanteenItem canteen) || in.getCount() != 1) return;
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
