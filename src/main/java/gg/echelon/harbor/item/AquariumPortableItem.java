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

/**
 * AQUARIUM PORTABLE — le vivier de poche de l'expédition. Calqué sur le sac à
 * dos ({@link BackpackItem}) : contenu dans le NBT de l'item, clic droit pour
 * ouvrir. MAIS il n'accepte QUE des bocaux-créatures : c'est la glacière qui
 * ramène la pêche vivante du large jusqu'au raft.
 *
 * <p>Slots volontairement limités (1 rangée) : on ne rentre pas tout un banc
 * d'un coup → ça force les allers-retours mer ↔ ranch, cœur de la boucle.
 */
public class AquariumPortableItem extends Item {

    private static final int SIZE = 9;   // 1 rangée (écran GENERIC_9X1 vanilla)

    public AquariumPortableItem(Settings settings) { super(settings); }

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
                // UNIQUEMENT des bocaux-créatures (pas d'aquarium dans l'aquarium)
                return s.getItem() instanceof BocalCreatureItem;
            }
            @Override
            public void onClose(PlayerEntity player) {
                DefaultedList<ItemStack> out = DefaultedList.ofSize(SIZE, ItemStack.EMPTY);
                for (int i = 0; i < SIZE; i++) out.set(i, getStack(i));
                NbtCompound nbt = new NbtCompound();
                Inventories.writeNbt(nbt, out, player.getWorld().getRegistryManager());
                stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(nbt));
                player.getWorld().playSound(null, player.getBlockPos(),
                        SoundEvents.ITEM_BUCKET_EMPTY_FISH, SoundCategory.PLAYERS, 0.6f, 1.2f);
            }
        };
        for (int i = 0; i < SIZE; i++) inv.setStack(i, stacks.get(i));

        pl.openHandledScreen(new SimpleNamedScreenHandlerFactory(
                (syncId, playerInv, p) -> new GenericContainerScreenHandler(
                        ScreenHandlerType.GENERIC_9X1, syncId, playerInv, inv, 1),
                Text.translatable("item.harbor.portable_aquarium")));
        world.playSound(null, pl.getBlockPos(), SoundEvents.ITEM_BUCKET_FILL_FISH,
                SoundCategory.PLAYERS, 0.6f, 1.1f);
        return TypedActionResult.success(stack);
    }
}
