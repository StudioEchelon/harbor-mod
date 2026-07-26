package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Thirst;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

/**
 * GOURDE : 3 gorgées d'eau douce. Se remplit au purificateur. Vide, un clic
 * droit sur la mer permet de boire salé — ça désaltère à peine et ça rend
 * malade. La barre de durabilité montre le niveau d'eau.
 */
public class CanteenItem extends Item {

    /** nombre de gorgées quand le récipient est plein */
    protected final int capacity;

    public CanteenItem(Settings settings) { this(settings, 3); }

    public CanteenItem(Settings settings, int capacity) {
        super(settings);
        this.capacity = capacity;
    }

    public int capacity() { return capacity; }

    public boolean isFull(ItemStack stack) { return water(stack) >= capacity; }

    /** remplit à ras bord (purificateur, récupérateur de pluie). */
    public void fill(ItemStack stack) { setWater(stack, capacity); }

    public static int water(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? 0 : nc.copyNbt().getInt("water");
    }

    public void setWater(ItemStack stack, int w) {
        NbtCompound n = new NbtCompound();
        n.putInt("water", w);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
        stack.setDamage(capacity - Math.min(capacity, w));
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        ServerPlayerEntity pl = (ServerPlayerEntity) user;
        int w = water(stack);

        if (w > 0) {   // boire une gorgée d'eau douce
            setWater(stack, w - 1);
            Thirst.drink(pl, 7f);
            world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK,
                    SoundCategory.PLAYERS, 0.9f, 1.0f);
            return TypedActionResult.success(stack);
        }

        // gourde vide : viser la mer = gorgée salée (risquée)
        var hit = user.raycast(4.0, 0f, true);
        if (hit.getType() == HitResult.Type.BLOCK
                && world.getFluidState(((net.minecraft.util.hit.BlockHitResult) hit).getBlockPos())
                        .isIn(net.minecraft.registry.tag.FluidTags.WATER)) {
            Thirst.drink(pl, 3f);
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.POISON, 80, 0));
            pl.addStatusEffect(new StatusEffectInstance(StatusEffects.NAUSEA, 120, 0));
            pl.sendMessage(net.minecraft.text.Text.literal("§2🌊 Beurk… de l'eau de mer."), true);
            world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK,
                    SoundCategory.PLAYERS, 0.9f, 0.7f);
            return TypedActionResult.success(stack);
        }

        pl.sendMessage(net.minecraft.text.Text.literal("§7Gourde vide — remplis-la au purificateur."), true);
        return TypedActionResult.pass(stack);
    }
}
