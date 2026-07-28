package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborRaftItems;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.recipe.RecipeType;
import net.minecraft.recipe.input.SingleStackRecipeInput;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;

/**
 * GRILL — slot 0 : aliment cru, slot 1 : CARBURANT (planches, charbon ×4),
 * slot 2 : sortie. Cuisson d'une unité à la fois (recettes de four vanilla,
 * résultat obligatoirement comestible), 15 s : PLUS LENT que le fourneau
 * (10 s) mais son carburant, ce sont les planches du raft — pas besoin de
 * charbon. Fumée pendant la cuisson, DING de cloche quand c'est prêt.
 */
public class GrillBlockEntity extends MachineBlockEntity {

    private static final int COOK_TICKS = 300;

    /** l'unité en cours de cuisson. */
    public ItemStack cooking = ItemStack.EMPTY;
    private ItemStack result = ItemStack.EMPTY;
    private int timer;
    private int fuel = 0;      // ticks de feu restants
    private int fuelMax = 0;   // taille de la dernière recharge (jauge)

    public GrillBlockEntity(BlockPos pos, BlockState state) {
        super(HarborRaftItems.GRILL_BE, pos, state, MachineKind.GRILL.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.GRILL; }
    @Override public int progress() { return timer; }
    @Override public int progressMax() { return COOK_TICKS; }
    @Override public int fuelTicks() { return fuel; }
    @Override public int fuelTicksMax() { return Math.max(fuelMax, 1); }

    public int pct() { return Math.min(100, timer * 100 / COOK_TICKS); }
    public boolean lit() { return fuel > 0; }

    /** croque une unité du slot carburant si le feu est éteint. */
    private void reloadFuel(ServerWorld world) {
        if (fuel > 0) return;
        ItemStack f = input(1);
        int ticks = MachineKind.fuelTicks(f);
        if (ticks <= 0) return;
        f.decrement(1);
        fuel = ticks;
        fuelMax = ticks;
        markDirty();
        world.playSound(null, pos, SoundEvents.ITEM_FLINTANDSTEEL_USE, SoundCategory.BLOCKS, 0.6f, 1.0f);
    }

    /** l'aliment a-t-il une recette de cuisson comestible ? (clic droit direct) */
    public boolean cookable(ServerWorld world, ItemStack raw) {
        return !cookedOf(world, raw).isEmpty();
    }

    /** résultat de cuisson comestible, ou vide. */
    private ItemStack cookedOf(ServerWorld world, ItemStack raw) {
        if (raw.isEmpty()) return ItemStack.EMPTY;
        var match = world.getRecipeManager().getFirstMatch(
                RecipeType.SMELTING, new SingleStackRecipeInput(raw), world);
        if (match.isEmpty()) return ItemStack.EMPTY;
        ItemStack out = match.get().value().getResult(world.getRegistryManager());
        if (!out.contains(net.minecraft.component.DataComponentTypes.FOOD)) return ItemStack.EMPTY;
        return out.copy();
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;

        // rien sur le grill : on charge depuis le slot d'entrée (1×/s max)
        if (cooking.isEmpty()) {
            if (world.getTime() % 20 != 0) return;   // pas de scan de recette par tick
            ItemStack raw = input(0);
            if (raw.isEmpty()) return;
            ItemStack out = cookedOf(world, raw);
            if (out.isEmpty() || !canAcceptOutput(out)) return;
            cooking = raw.copyWithCount(1);
            result = out;
            timer = 0;
            raw.decrement(1);
            markDirty();
            world.playSound(null, pos, SoundEvents.BLOCK_CAMPFIRE_CRACKLE, SoundCategory.BLOCKS, 1f, 1f);
            return;
        }

        // le feu ne brûle QUE pendant la cuisson ; à sec, la viande attend
        reloadFuel(world);
        if (fuel <= 0) {
            if (world.getTime() % 200 == 0) {
                world.spawnParticles(ParticleTypes.SMOKE,   // filet de fumée froide : « nourris-moi »
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.05, 0.02, 0.05, 0.0);
            }
            return;
        }
        // cuisson terminée mais sortie pleine : le plat reste au chaud SANS
        // continuer à brûler du carburant (sinon la réserve partait en fumée
        // pour rien, silencieusement, tant que le joueur ne venait pas vider).
        if (timer >= COOK_TICKS && !canAcceptOutput(result)) {
            if (world.getTime() % 200 == 0) {
                world.spawnParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.05, 0.02, 0.05, 0.0);
            }
            return;
        }
        fuel--;
        timer++;
        if (timer % 20 == 0) {
            world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 2, 0.15, 0.05, 0.15, 0.008);
        }
        if (timer % 60 == 0) {
            world.playSound(null, pos, SoundEvents.BLOCK_CAMPFIRE_CRACKLE, SoundCategory.BLOCKS, 0.35f, 1f);
        }
        if (timer >= COOK_TICKS) {
            if (!canAcceptOutput(result)) return;   // sortie pleine : le plat reste au chaud
            insertOutput(result.copy());
            // DING : le plat est prêt, on l'entend depuis l'autre bout du raft
            world.playSound(null, pos, SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(),
                    SoundCategory.BLOCKS, 0.9f, 1.4f);
            cooking = ItemStack.EMPTY;
            result = ItemStack.EMPTY;
            timer = 0;
            markDirty();
        }
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        if (!cooking.isEmpty()) nbt.put("Cooking", cooking.encode(registries));
        if (!result.isEmpty()) nbt.put("Result", result.encode(registries));
        nbt.putInt("Timer", timer);
        nbt.putInt("Fuel", fuel);
        nbt.putInt("FuelMax", fuelMax);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        cooking = nbt.contains("Cooking")
                ? ItemStack.fromNbt(registries, nbt.getCompound("Cooking")).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY;
        result = nbt.contains("Result")
                ? ItemStack.fromNbt(registries, nbt.getCompound("Result")).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY;
        timer = nbt.getInt("Timer");
        fuel = nbt.getInt("Fuel");
        fuelMax = nbt.getInt("FuelMax");
        // MIGRATION : avant le carburant, le slot 1 était la SORTIE (plat cuit).
        ItemStack legacy = getItems().get(1);
        if (!legacy.isEmpty() && !MachineKind.isFuel(legacy) && getItems().get(2).isEmpty()) {
            getItems().set(2, legacy);
            getItems().set(1, ItemStack.EMPTY);
        }
    }
}
