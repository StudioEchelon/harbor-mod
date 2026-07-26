package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborChests;
import net.minecraft.client.gui.screen.ingame.HandledScreens;

/** Câblage client des coffres progressifs : un seul écran pour les 3 paliers
 *  (la taille voyage dans le payload de l'ExtendedScreenHandlerType). */
public final class HarborChestsClient {

    private HarborChestsClient() {}

    public static void init() {
        HandledScreens.register(HarborChests.CHEST_SCREEN_HANDLER, HarborChestScreen::new);
        // éditeur de kit (staff) : même famille d'écran sobre
        HandledScreens.register(gg.echelon.harbor.game.Kits.KIT_EDIT_HANDLER, KitEditScreen::new);
    }
}
