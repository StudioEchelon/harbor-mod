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
    /** machines à ÉTAT (spawner, écloserie, phares, totem, épouvantail). */
    public static ExtendedScreenHandlerType<gg.echelon.harbor.screen.HarborUtilityScreenHandler,
            gg.echelon.harbor.screen.UtilityKind> UTILITY_SCREEN_HANDLER;

    private HarborMachines() {}

    public static void init() {
        MACHINE_SCREEN_HANDLER = Registry.register(Registries.SCREEN_HANDLER,
                Identifier.of(Harbor.MOD_ID, "machine"),
                new ExtendedScreenHandlerType<>(HarborMachineScreenHandler::new,
                        MachineKind.PACKET_CODEC));
        UTILITY_SCREEN_HANDLER = Registry.register(Registries.SCREEN_HANDLER,
                Identifier.of(Harbor.MOD_ID, "utility"),
                new ExtendedScreenHandlerType<>(gg.echelon.harbor.screen.HarborUtilityScreenHandler::new,
                        gg.echelon.harbor.screen.UtilityKind.PACKET_CODEC));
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

    /**
     * DÉPÔT DIRECT façon Raft : verse la pile en main dans le slot {@code slot}
     * de la machine (fusion ou slot vide). {@code true} si au moins 1 item est
     * entré — l'appelant joue alors le son de dépôt.
     */
    public static boolean feedSlot(MachineBlockEntity be, int slot, net.minecraft.item.ItemStack hand) {
        if (hand.isEmpty()) return false;
        net.minecraft.item.ItemStack cur = be.getStack(slot);
        if (cur.isEmpty()) {
            be.setStack(slot, hand.copy());
            hand.setCount(0);
            return true;
        }
        if (net.minecraft.item.ItemStack.areItemsAndComponentsEqual(cur, hand)) {
            int move = Math.min(cur.getMaxCount() - cur.getCount(), hand.getCount());
            if (move <= 0) return false;
            cur.increment(move);
            hand.decrement(move);
            be.markDirty();
            return true;
        }
        return false;
    }

    /**
     * RETRAIT DIRECT façon Raft : main vide → la première pile de SORTIE part
     * dans l'inventaire du joueur. {@code true} si quelque chose a été pris.
     */
    public static boolean takeOutput(MachineBlockEntity be, PlayerEntity player) {
        boolean any = false;
        for (int i = be.kind().inputs(); i < be.size(); i++) {
            net.minecraft.item.ItemStack out = be.getStack(i);
            if (out.isEmpty()) continue;
            be.setStack(i, net.minecraft.item.ItemStack.EMPTY);
            if (!player.giveItemStack(out)) player.dropItem(out, false);
            any = true;
        }
        if (any) be.markDirty();
        return any;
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
