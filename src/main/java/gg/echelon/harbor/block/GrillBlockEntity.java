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
 * GRILL — slot 0 : aliment cru, slot 1 : sortie. Cuisson d'une unité à la fois
 * (recettes de four vanilla, résultat obligatoirement comestible), 8 s.
 * La logique de cuisson est celle d'origine, simplement rebranchée sur les
 * slots au lieu de la main du joueur ; le plat cuit tombe dans le slot 1.
 */
public class GrillBlockEntity extends MachineBlockEntity {

    private static final int COOK_TICKS = 160;

    /** l'unité en cours de cuisson. */
    public ItemStack cooking = ItemStack.EMPTY;
    private ItemStack result = ItemStack.EMPTY;
    private int timer;

    public GrillBlockEntity(BlockPos pos, BlockState state) {
        super(HarborRaftItems.GRILL_BE, pos, state, MachineKind.GRILL.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.GRILL; }
    @Override public int progress() { return timer; }
    @Override public int progressMax() { return COOK_TICKS; }

    public int pct() { return Math.min(100, timer * 100 / COOK_TICKS); }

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

        timer++;
        if (timer % 20 == 0) {
            world.spawnParticles(ParticleTypes.SMOKE,
                    pos.getX() + 0.5, pos.getY() + 1.1, pos.getZ() + 0.5, 3, 0.2, 0.05, 0.2, 0.01);
        }
        if (timer >= COOK_TICKS) {
            if (!canAcceptOutput(result)) return;   // sortie pleine : le plat reste au chaud
            insertOutput(result.copy());
            world.playSound(null, pos, SoundEvents.ENTITY_ITEM_PICKUP, SoundCategory.BLOCKS, 0.8f, 0.7f);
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
    }
}
