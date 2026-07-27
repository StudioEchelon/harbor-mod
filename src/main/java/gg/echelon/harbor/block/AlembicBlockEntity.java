package gg.echelon.harbor.block;

import gg.echelon.harbor.HarborAlembic;
import gg.echelon.harbor.game.HarborPotions;
import gg.echelon.harbor.screen.MachineKind;
import net.minecraft.block.BlockState;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.potion.Potion;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * L'ALAMBIC EN SPHÈNE — brasse PLUS VITE que le chaudron vanilla (100 ticks
 * = 5 s au lieu de 400 ticks = 20 s, ×4) et débrouille des recettes
 * EXCLUSIVES : les 7 potions Harbor ({@link HarborPotions}) ne sont
 * brassables QU'ICI, jamais publiées au registre de brassage vanilla.
 *
 * <p>Slot 0 : bouteille d'eau · slot 1 : ingrédient · slot 2 : carburant
 * (poudre de blaze, façon chaudron : 1 poudre = {@link #CHARGES_PER_POWDER}
 * brassages) · slot 3 : sortie (potion Harbor).</p>
 */
public class AlembicBlockEntity extends MachineBlockEntity {

    /** vitesse : 4× le chaudron vanilla (400 ticks). */
    public static final int BREW_TICKS = 100;
    public static final int CHARGES_PER_POWDER = 20;

    /** table de recettes EXCLUSIVE : ingrédient → potion Harbor. */
    private static final Map<String, java.util.function.Supplier<RegistryEntry<Potion>>> RECIPES = new LinkedHashMap<>();
    static {
        RECIPES.put("harbor:echelonium", () -> HarborPotions.STRENGTH_KRAKEN);
        RECIPES.put("harbor:zircon_ingot", () -> HarborPotions.SWIFTNESS_ABYSSAL);
        RECIPES.put("harbor:sphene", () -> HarborPotions.REGENERATION_CORAIL);
        RECIPES.put("minecraft:kelp", () -> HarborPotions.SEA_LEGS);
        RECIPES.put("minecraft:ink_sac", () -> HarborPotions.DEEP_EYE);
        RECIPES.put("harbor:raw_lanternfish", () -> HarborPotions.SHARK_BLOOD);
        RECIPES.put("minecraft:phantom_membrane", () -> HarborPotions.DEAD_CALM);
    }

    /** un item est-il un ingrédient d'alambic reconnu ? (filtre du slot 1) */
    public static boolean isIngredient(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Identifier id = net.minecraft.registry.Registries.ITEM.getId(stack.getItem());
        return RECIPES.containsKey(id.toString());
    }

    private static RegistryEntry<Potion> potionFor(ItemStack ingredient) {
        Identifier id = net.minecraft.registry.Registries.ITEM.getId(ingredient.getItem());
        var supplier = RECIPES.get(id.toString());
        return supplier == null ? null : supplier.get();
    }

    private int timer;
    private int charges;

    public AlembicBlockEntity(BlockPos pos, BlockState state) {
        super(HarborAlembic.ALEMBIC_BE, pos, state, MachineKind.ALEMBIC.slotCount());
    }

    @Override public MachineKind kind() { return MachineKind.ALEMBIC; }
    @Override public int progress() { return timer; }
    @Override public int progressMax() { return BREW_TICKS; }
    @Override public int fuelTicks() { return charges; }
    @Override public int fuelTicksMax() { return Math.max(CHARGES_PER_POWDER, 1); }

    public int pct() { return Math.min(100, timer * 100 / BREW_TICKS); }
    public boolean lit() { return charges > 0; }

    private void reloadFuel(ServerWorld world) {
        if (charges > 0) return;
        ItemStack powder = input(2);
        if (powder.isEmpty() || !powder.isOf(Items.BLAZE_POWDER)) return;
        powder.decrement(1);
        charges = CHARGES_PER_POWDER;
        markDirty();
        world.playSound(null, pos, SoundEvents.ITEM_FIRECHARGE_USE, SoundCategory.BLOCKS, 0.5f, 1.4f);
    }

    void tickServer() {
        ServerWorld world = (ServerWorld) getWorld();
        if (world == null) return;
        if (world.getTime() % 5 != 0) return;   // gate léger : le brassage est rapide, pas besoin du tick complet

        ItemStack bottle = input(0);
        ItemStack ingredient = input(1);
        if (bottle.isEmpty() || ingredient.isEmpty()) { timer = 0; return; }
        RegistryEntry<Potion> potion = potionFor(ingredient);
        if (potion == null) { timer = 0; return; }
        ItemStack out = PotionContentsComponent.createStack(Items.POTION, potion);
        if (!canAcceptOutput(out)) return;

        reloadFuel(world);
        if (charges <= 0) {
            if (world.getTime() % 200 == 0) {
                world.spawnParticles(ParticleTypes.SMOKE,
                        pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0.05, 0.02, 0.05, 0.0);
            }
            return;
        }

        timer += 5;
        if (timer % 20 == 0) {
            world.spawnParticles(ParticleTypes.BUBBLE_POP,
                    pos.getX() + 0.5, pos.getY() + 0.9, pos.getZ() + 0.5, 4, 0.2, 0.15, 0.2, 0.02);
        }
        if (timer >= BREW_TICKS) {
            charges--;
            bottle.decrement(1);
            ingredient.decrement(1);
            insertOutput(out);
            timer = 0;
            markDirty();
            world.playSound(null, pos, SoundEvents.BLOCK_BREWING_STAND_BREW, SoundCategory.BLOCKS, 1f, 1.2f);
        }
    }

    @Override
    protected void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.writeNbt(nbt, registries);
        nbt.putInt("Timer", timer);
        nbt.putInt("Charges", charges);
    }

    @Override
    protected void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registries) {
        super.readNbt(nbt, registries);
        timer = nbt.getInt("Timer");
        charges = nbt.getInt("Charges");
    }
}
