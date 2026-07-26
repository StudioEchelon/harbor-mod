package gg.echelon.harbor.item;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventories;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.screen.SimpleNamedScreenHandlerFactory;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.world.World;

/** SAC À DOS : 9 slots dans l'item (NBT), clic droit pour ouvrir. */
public class BackpackItem extends Item {

    private static final int SIZE = 9;

    public BackpackItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        ServerPlayerEntity pl = (ServerPlayerEntity) user;

        // lecture du contenu depuis l'item
        DefaultedList<ItemStack> stacks = DefaultedList.ofSize(SIZE, ItemStack.EMPTY);
        NbtComponent nc = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (nc != null) Inventories.readNbt(nc.copyNbt(), stacks, world.getRegistryManager());

        SimpleInventory inv = new SimpleInventory(SIZE) {
            @Override
            public boolean isValid(int slot, ItemStack s) {
                return !(s.getItem() instanceof BackpackItem);   // pas de sac dans le sac
            }
            @Override
            public void onClose(PlayerEntity player) {
                // resauve dans l'item à la fermeture
                DefaultedList<ItemStack> out = DefaultedList.ofSize(SIZE, ItemStack.EMPTY);
                for (int i = 0; i < SIZE; i++) out.set(i, getStack(i));
                NbtCompound nbt = new NbtCompound();
                Inventories.writeNbt(nbt, out, player.getWorld().getRegistryManager());
                stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
                player.getWorld().playSound(null, player.getBlockPos(),
                        SoundEvents.ITEM_ARMOR_EQUIP_LEATHER.value(), SoundCategory.PLAYERS, 0.7f, 0.9f);
            }
        };
        for (int i = 0; i < SIZE; i++) inv.setStack(i, stacks.get(i));

        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, playerInv, p) -> new GenericContainerScreenHandler(
                        ScreenHandlerType.GENERIC_9X1, syncId, playerInv, inv, 1),
                Text.translatable("item.harbor.backpack")));
        world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_ARMOR_EQUIP_LEATHER.value(),
                SoundCategory.PLAYERS, 0.7f, 1.1f);
        return TypedActionResult.success(stack);
    }
}
