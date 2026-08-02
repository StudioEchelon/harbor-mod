package gg.echelon.harbor.client;

import gg.echelon.harbor.HarborMachines;
import net.minecraft.client.gui.screen.ingame.HandledScreens;

/** Câblage client des machines : un seul écran pour toutes (le MachineKind
 *  voyage dans le payload de l'ExtendedScreenHandlerType). */
public final class HarborMachinesClient {

    private HarborMachinesClient() {}

    public static void init() {
        HandledScreens.register(HarborMachines.MACHINE_SCREEN_HANDLER, HarborMachineScreen::new);
        HandledScreens.register(HarborMachines.UTILITY_SCREEN_HANDLER, HarborUtilityScreen::new);
    }
}
