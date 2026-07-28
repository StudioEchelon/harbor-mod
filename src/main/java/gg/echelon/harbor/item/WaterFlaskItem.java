package gg.echelon.harbor.item;

import gg.echelon.harbor.game.Thirst;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/**
 * FLACON D'EAU — les deux maillons visibles du circuit de soif :
 * <ul>
 *   <li><b>eau salée</b> (vert saumâtre) : ce qu'on ramasse en plongeant une
 *       bouteille dans la mer. Buvable, mais c'est un piège assumé : presque
 *       pas d'hydratation et du sel qui fait fondre la jauge (voir
 *       {@link Thirst#drinkSalt}) ;</li>
 *   <li><b>eau douce</b> (bleu clair) : ce qui sort du purificateur. Hydrate et
 *       rince le sel.</li>
 * </ul>
 * Nom coloré + tooltip explicite : on ne doit JAMAIS confondre les deux dans
 * l'inventaire. Boire rend la bouteille en verre (boucle fermée, zéro perte).
 */
public class WaterFlaskItem extends Item {

    private final boolean salty;
    private final float hydration;

    public WaterFlaskItem(Settings settings, boolean salty, float hydration) {
        super(settings);
        this.salty = salty;
        this.hydration = hydration;
    }

    public boolean salty() { return salty; }
    public float hydration() { return hydration; }

    @Override
    public Text getName(ItemStack stack) {
        return Text.translatable(getTranslationKey(stack))
                .formatted(salty ? Formatting.DARK_GREEN : Formatting.AQUA);
    }

    // NB : les lignes de tooltip passent par HarborTooltipInfo (système Harbor),
    // pas par appendTooltip — sinon elles seraient dessinées deux fois.

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        if (!(user instanceof ServerPlayerEntity pl)) return TypedActionResult.pass(stack);

        if (salty) {
            Thirst.drinkSalt(pl);
        } else {
            Thirst.drink(pl, hydration, "§b💧 §fEau douce");
            world.playSound(null, pl.getBlockPos(), net.minecraft.sound.SoundEvents.ENTITY_GENERIC_DRINK,
                    net.minecraft.sound.SoundCategory.PLAYERS, 0.9f, 1.0f);
        }

        if (!pl.isCreative()) {
            stack.decrement(1);
            ItemStack empty = new ItemStack(Items.GLASS_BOTTLE);
            if (!pl.getInventory().insertStack(empty)) pl.dropItem(empty, false);
        }
        return TypedActionResult.success(stack);
    }
}
