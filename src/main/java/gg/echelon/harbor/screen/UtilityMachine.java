package gg.echelon.harbor.screen;

import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.PropertyDelegate;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/**
 * Contrat des machines à ÉTAT : le BlockEntity fournit son {@link UtilityKind},
 * un {@link PropertyDelegate} de {@value UtilityKind#PROPS} entiers (la seule
 * donnée poussée au client écran ouvert) et, s'il est réglable, la réponse aux
 * boutons. Toute la plomberie d'ouverture est fournie en défaut — un BE
 * n'écrit que {@code utilityKind()} et {@code utilityProps()}.
 */
public interface UtilityMachine extends ExtendedScreenHandlerFactory<UtilityKind> {

    UtilityKind utilityKind();

    PropertyDelegate utilityProps();

    /** clic sur un bouton de l'écran (ClickButtonC2SPacket) — serveur seul juge. */
    default boolean utilityButton(int id) { return false; }

    /** même règle que les inventaires : bloc toujours là + joueur à 8 blocs. */
    default boolean utilityCanUse(PlayerEntity player) {
        if (!(this instanceof BlockEntity be)) return true;
        var world = be.getWorld();
        var pos = be.getPos();
        return world != null && world.getBlockEntity(pos) == be
                && player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64;
    }

    @Override
    default UtilityKind getScreenOpeningData(ServerPlayerEntity player) { return utilityKind(); }

    @Override
    default Text getDisplayName() { return Text.translatable(utilityKind().titleKey()); }

    @Override
    default ScreenHandler createMenu(int syncId, PlayerInventory inv, PlayerEntity player) {
        return new HarborUtilityScreenHandler(syncId, inv, utilityKind(), utilityProps(), this);
    }
}
