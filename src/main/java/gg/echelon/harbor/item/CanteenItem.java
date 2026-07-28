package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Thirst;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.world.World;

/**
 * GOURDE rechargeable — le récipient à PLUSIEURS charges du circuit de soif.
 * Elle transporte deux natures d'eau, jamais mélangées :
 * <ul>
 *   <li><b>douce</b> (purificateur, récupérateur de pluie) : chaque gorgée
 *       hydrate et rince le sel ;</li>
 *   <li><b>salée</b> : on la remplit d'un clic droit sur la mer. La gourde est
 *       alors renommée et colorée « eau salée » — impossible de se tromper — et
 *       boire dedans applique le malus de sel.</li>
 * </ul>
 * La barre de durabilité montre le niveau. Toute action parle (message
 * actionbar + son) : remplir, boire, échouer.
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

    /** remplit à ras bord d'eau DOUCE (purificateur, récupérateur de pluie). */
    public void fill(ItemStack stack) { setWater(stack, capacity, false); }

    /** remplit à ras bord d'eau SALÉE (puisée à la mer). */
    public void fillSalt(ItemStack stack) { setWater(stack, capacity, true); }

    public static int water(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        return nc == null ? 0 : nc.copyNbt().getInt("water");
    }

    /** l'eau contenue est-elle salée ? (une gourde vide n'est jamais « salée ») */
    public static boolean isSalt(ItemStack stack) {
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        return nc != null && nc.copyNbt().getBoolean("salt") && water(stack) > 0;
    }

    public void setWater(ItemStack stack, int w) { setWater(stack, w, isSalt(stack)); }

    public void setWater(ItemStack stack, int w, boolean salt) {
        NbtCompound n = new NbtCompound();
        n.putInt("water", w);
        if (salt && w > 0) n.putBoolean("salt", true);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(n));
        stack.setDamage(capacity - Math.min(capacity, w));
    }

    /** transforme le contenu salé en eau douce (sortie du purificateur). */
    public void desalt(ItemStack stack) { setWater(stack, water(stack), false); }

    @Override
    public Text getName(ItemStack stack) {
        if (water(stack) <= 0) {
            return Text.translatable(getTranslationKey(stack)).formatted(Formatting.GRAY);
        }
        return isSalt(stack)
                ? Text.translatable("item.harbor.canteen.salt").formatted(Formatting.DARK_GREEN)
                : Text.translatable(getTranslationKey(stack)).formatted(Formatting.AQUA);
    }

    // NB : les lignes de tooltip passent par HarborTooltipInfo (système Harbor),
    // pas par appendTooltip — sinon elles seraient dessinées deux fois.

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        if (!(user instanceof ServerPlayerEntity pl)) return TypedActionResult.pass(stack);
        int w = water(stack);

        if (w > 0) {
            boolean salt = isSalt(stack);
            setWater(stack, w - 1, salt);
            if (salt) {
                Thirst.drinkSalt(pl);
            } else {
                Thirst.drink(pl, 7f, "§b💧 §fGourde");
                world.playSound(null, pl.getBlockPos(), SoundEvents.ENTITY_GENERIC_DRINK,
                        SoundCategory.PLAYERS, 0.9f, 1.0f);
            }
            return TypedActionResult.success(stack);
        }

        // gourde vide : clic droit sur la mer = on PUISE (on ne boit plus au ras
        // de l'eau). L'eau salée devient un contenu qu'on VOIT et qu'on peut
        // purifier — c'est la première étape lisible du circuit.
        if (lookingAtWater(pl)) {
            fillSalt(stack);
            world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BOTTLE_FILL,
                    SoundCategory.PLAYERS, 0.9f, 0.8f);
            pl.sendMessage(Text.literal("§2🌊 §fGourde remplie d'§2eau salée §7("
                    + capacity + " gorgées) §8— distille-la au purificateur."), true);
            return TypedActionResult.success(stack);
        }

        pl.sendMessage(Text.literal("§7Gourde vide — puise à la mer, "
                + "ou remplis-la au purificateur / récupérateur de pluie."), true);
        return TypedActionResult.pass(stack);
    }

    /** le joueur vise-t-il (ou baigne-t-il dans) de l'eau ? */
    public static boolean lookingAtWater(PlayerEntity pl) {
        if (pl.isSubmergedInWater()) return true;
        HitResult hit = pl.raycast(5.0, 0f, true);
        return hit.getType() == HitResult.Type.BLOCK
                && pl.getWorld().getFluidState(((BlockHitResult) hit).getBlockPos()).isIn(FluidTags.WATER);
    }
}
