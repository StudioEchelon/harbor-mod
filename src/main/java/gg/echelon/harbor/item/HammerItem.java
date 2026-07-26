package gg.echelon.harbor.item;

import net.minecraft.block.BlockState;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/**
 * MARTEAU Ex Nihilo : casser cobble→gravel→sand→dust. Tier = chance de
 * double drop. La conversion est câblée dans HarborExNihilo (event de casse).
 */
public class HammerItem extends Item {

    /** 0=bois 1=pierre 2=fer 3=diamant → 0/15/30/50 % de double drop. */
    public final int tier;

    public HammerItem(Settings settings, int tier) {
        super(settings);
        this.tier = tier;
    }

    public float doubleChance() {
        return switch (tier) { case 1 -> 0.15f; case 2 -> 0.30f; case 3 -> 0.50f; default -> 0f; };
    }

    @Override
    public float getMiningSpeed(ItemStack stack, BlockState state) {
        // marteau efficace sur pierre/sable/gravier
        return 2.0f + tier * 2.0f;
    }
}
