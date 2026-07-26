package gg.echelon.harbor.mixin;

import gg.echelon.harbor.item.EmeraldBookItem;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.AnvilScreenHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * ENCLUME × GRIMOIRE D'ÉMERAUDE.
 *
 * <p>Vanilla lit les enchantements d'un item via
 * {@code EnchantmentHelper.getEnchantments(stack)}, qui délègue à
 * {@code getEnchantmentsComponentType(stack)} :
 * <pre>
 *   stack.isOf(Items.ENCHANTED_BOOK) ? STORED_ENCHANTMENTS : ENCHANTMENTS
 * </pre>
 * Autrement dit, seul {@code minecraft:enchanted_book} — l'item exact — voit ses
 * {@code STORED_ENCHANTMENTS} lus. Notre grimoire porte bien le composant, mais
 * l'enclume lisait son composant {@code ENCHANTMENTS} (absent) → liste vide →
 * aucun enchantement transféré : le livre « ne faisait rien ».
 *
 * <p>On redirige donc uniquement le 2<sup>e</sup> appel de
 * {@code AnvilScreenHandler.updateResult()} (ordinal 1 = le stack de l'emplacement
 * de droite, le « livre »). Tout le reste de la logique vanilla marche déjà :
 * <ul>
 *   <li>{@code bl = stack2.contains(STORED_ENCHANTMENTS)} est déjà component-based
 *       → le grimoire est reconnu comme livre (pas de rejet item≠item, coût de
 *       forge divisé par deux comme un livre enchanté) ;</li>
 *   <li>{@code enchantment.isAcceptableItem(target)} applique les
 *       {@code supported_items} des JSON → pas d'enchant de casque sur une épée ;</li>
 *   <li>le cumul {@code niveau == niveau ? niveau+1 : max} est celui de vanilla ;</li>
 *   <li>le résultat passe par {@code EnchantmentHelper.set(target, ...)} qui écrit
 *       {@code ENCHANTMENTS} sur l'outil → vrai enchantement, lu par
 *       {@code EmeraldEnchants} et affiché en tooltip ;</li>
 *   <li>{@code onTakeOutput} vide l'emplacement de droite → le grimoire est consommé.</li>
 * </ul>
 *
 * <p>Un grimoire vierge (sans {@code STORED_ENCHANTMENTS}) est refusé par vanilla
 * avant même d'arriver ici : {@code bl} est faux et l'item de gauche n'est pas du
 * même type → résultat vide. La révélation au clic droit reste obligatoire.
 *
 * <p>La redirection est volontairement locale à l'enclume : on ne touche pas
 * {@code EnchantmentHelper} globalement, donc tenir un grimoire en main
 * n'applique aucun effet.
 */
@Mixin(AnvilScreenHandler.class)
public class AnvilEmeraldBookMixin {

    @Redirect(
            method = "updateResult",
            at = @At(
                    value = "INVOKE",
                    ordinal = 1,
                    target = "Lnet/minecraft/enchantment/EnchantmentHelper;"
                            + "getEnchantments(Lnet/minecraft/item/ItemStack;)"
                            + "Lnet/minecraft/component/type/ItemEnchantmentsComponent;"
            )
    )
    private ItemEnchantmentsComponent harbor$readEmeraldBook(ItemStack stack) {
        if (stack.getItem() instanceof EmeraldBookItem) {
            return stack.getOrDefault(DataComponentTypes.STORED_ENCHANTMENTS,
                    ItemEnchantmentsComponent.DEFAULT);
        }
        return EnchantmentHelper.getEnchantments(stack);
    }
}
