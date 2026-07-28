package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborBlocks;
import gg.echelon.harbor.game.ZirconElement;
import net.fabricmc.fabric.api.client.rendering.v1.ColorProviderRegistry;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.DyedColorComponent;
import net.minecraft.item.Item;

/**
 * TEINTE D'ICÔNE DE L'ARMURE EN ZIRCON — la moitié CLIENT du « l'armure change
 * de couleur » (l'autre moitié est {@link ZirconElement#syncDye}, côté serveur).
 *
 * <p>Sur le CORPS, la couleur vient toute seule : le matériau zircon déclare sa
 * couche d'armure {@code dyeable = true} (HarborBlocks:366-367), donc le rendu
 * vanilla multiplie déjà la texture par le {@code DYED_COLOR} de la pièce.
 * Restait l'ICÔNE d'inventaire : {@code minecraft:item/generated} donne à
 * {@code layer0} le tintIndex 0, qu'aucun fournisseur ne colorait — l'objet
 * gardait donc la même image quel que soit son thème. C'est ce trou-là qu'on
 * bouche ici.</p>
 *
 * <p>Repli sur {@link ZirconElement#color} quand la pile n'a pas encore de
 * {@code DYED_COLOR} (pièce d'avant, ou {@code /give} brut) : l'icône est juste
 * en avance sur le serveur, qui recalera la teinte au prochain tick d'aura.</p>
 */
public final class ZirconDyeClient {

    private ZirconDyeClient() {}

    public static void init() {
        Item[] pieces = {
                HarborBlocks.ZIRCON_HELMET, HarborBlocks.ZIRCON_CHESTPLATE,
                HarborBlocks.ZIRCON_LEGGINGS, HarborBlocks.ZIRCON_BOOTS
        };
        ColorProviderRegistry.ITEM.register((stack, tintIndex) -> {
            if (tintIndex > 0) return 0xFFFFFF;               // couches de détail : jamais teintées
            DyedColorComponent dyed = stack.get(DataComponentTypes.DYED_COLOR);
            return dyed != null ? dyed.rgb() : ZirconElement.color(ZirconElement.get(stack));
        }, pieces);
    }
}
