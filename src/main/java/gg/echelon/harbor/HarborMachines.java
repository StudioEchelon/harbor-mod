package gg.echelon.harbor;

import gg.echelon.harbor.block.MachineBlockEntity;
import gg.echelon.harbor.screen.HarborMachineScreenHandler;
import gg.echelon.harbor.screen.MachineKind;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.ItemScatterer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * MACHINES HARBOR — un unique ScreenHandlerType générique pour tous les blocs
 * à interface (grill, tamis, creusets, compost, purificateur, récupérateur de
 * pluie, filet, collecteur, bac de culture).
 *
 * Câblage : Harbor.onInitialize → HarborMachines.init()
 *           HarborClient.onInitializeClient → HarborMachinesClient.init()
 */
public final class HarborMachines {

    public static ExtendedScreenHandlerType<HarborMachineScreenHandler, MachineKind> MACHINE_SCREEN_HANDLER;

    private HarborMachines() {}

    public static void init() {
        MACHINE_SCREEN_HANDLER = Registry.register(Registries.SCREEN_HANDLER,
                Identifier.of(Harbor.MOD_ID, "machine"),
                new ExtendedScreenHandlerType<>(HarborMachineScreenHandler::new,
                        MachineKind.PACKET_CODEC));
    }

    /** ouverture serveur commune : clic droit → écran de la machine. */
    public static ActionResult open(World world, BlockPos pos, PlayerEntity player) {
        if (world.isClient) return ActionResult.SUCCESS;
        if (player instanceof ServerPlayerEntity spl
                && world.getBlockEntity(pos) instanceof MachineBlockEntity be) {
            spl.openHandledScreen(be);
        }
        return ActionResult.SUCCESS;
    }

    /** casse du bloc : le contenu tombe au sol, jamais détruit. */
    public static void scatter(BlockState state, World world, BlockPos pos, BlockState newState) {
        if (state.isOf(newState.getBlock())) return;
        if (world.getBlockEntity(pos) instanceof Inventory inv) {
            ItemScatterer.spawn(world, pos, inv);
            world.updateComparators(pos, state.getBlock());
        }
    }
}
