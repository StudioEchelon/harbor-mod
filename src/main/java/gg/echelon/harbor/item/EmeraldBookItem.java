package gg.echelon.harbor.item;

import gg.echelon.harbor.game.EmeraldEnchants;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * Livre émeraude — porte un enchantement de la famille Émeraude (STORED_ENCHANTMENTS,
 * donc applicable à l'enclume comme un livre enchanté). Un livre vierge se
 * "révèle" au clic droit : il tire un des 15 enchants au hasard.
 */
public class EmeraldBookItem extends Item {

    public EmeraldBookItem(Settings settings) {
        super(settings);
    }

    /** le livre porte-t-il déjà un enchant ? */
    private static boolean revealed(ItemStack stack) {
        var stored = stack.get(DataComponentTypes.STORED_ENCHANTMENTS);
        return stored != null && !stored.isEmpty();
    }

    /** fabrique un livre déjà enchanté (loot, révélation). */
    public static ItemStack of(ServerWorld world, RegistryKey<Enchantment> key, int level) {
        ItemStack out = new ItemStack(gg.echelon.harbor.HarborBlocks.EMERALD_BOOK);
        RegistryEntry<Enchantment> entry = world.getRegistryManager()
                .get(RegistryKeys.ENCHANTMENT).getEntry(key.getValue()).orElse(null);
        if (entry != null) {
            var builder = new ItemEnchantmentsComponent.Builder(ItemEnchantmentsComponent.DEFAULT);
            builder.add(entry, level);
            out.set(DataComponentTypes.STORED_ENCHANTMENTS, builder.build());
        }
        return out;
    }

    /** livre enchanté au hasard parmi les 15 (niveau aléatoire dans la plage). */
    public static ItemStack random(ServerWorld world) {
        RegistryKey<Enchantment> key = EmeraldEnchants.ALL.get(
                world.random.nextInt(EmeraldEnchants.ALL.size()));
        var entry = world.getRegistryManager().get(RegistryKeys.ENCHANTMENT)
                .getEntry(key.getValue()).orElse(null);
        int max = entry != null ? entry.value().getMaxLevel() : 1;
        return of(world, key, 1 + world.random.nextInt(max));
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (revealed(stack)) return TypedActionResult.pass(stack);
        if (world instanceof ServerWorld sw) {
            // révélation : un enchant émeraude au hasard
            ItemStack revealedBook = random(sw);
            stack.decrement(1);
            if (!user.giveItemStack(revealedBook)) user.dropItem(revealedBook, false);
            world.playSound(null, user.getBlockPos(), SoundEvents.BLOCK_ENCHANTMENT_TABLE_USE,
                    SoundCategory.PLAYERS, 0.8f, 1.4f);
        }
        return TypedActionResult.success(stack, world.isClient);
    }

    @Override
    public Text getName(ItemStack stack) {
        return super.getName(stack).copy().formatted(Formatting.GREEN);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context,
                              List<Text> tooltip, TooltipType type) {
        if (!revealed(stack)) {
            tooltip.add(Text.translatable("item.harbor.emerald_book.hint")
                    .formatted(Formatting.DARK_GREEN, Formatting.ITALIC));
        } else {
            tooltip.add(Text.translatable("item.harbor.emerald_book.apply")
                    .formatted(Formatting.DARK_GREEN, Formatting.ITALIC));
        }
    }

    @Override
    public boolean hasGlint(ItemStack stack) {
        return revealed(stack);
    }
}
