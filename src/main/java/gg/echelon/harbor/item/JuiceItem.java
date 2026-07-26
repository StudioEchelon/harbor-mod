package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Thirst;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;

/** Boisson qui nourrit (FoodComponent) ET hydrate (jauge de soif). */
public class JuiceItem extends Item {

    private final float hydration;

    public JuiceItem(Settings settings, float hydration) {
        super(settings);
        this.hydration = hydration;
    }

    /** gouttes de soif rendues (lecture tooltip). */
    public float hydration() { return hydration; }

    @Override
    public ItemStack finishUsing(ItemStack stack, World world, LivingEntity user) {
        if (!world.isClient && user instanceof ServerPlayerEntity pl) {
            Thirst.drink(pl, hydration);
        }
        return super.finishUsing(stack, world, user);
    }
}
