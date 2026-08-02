package gg.echelon.harbor.block;

import gg.echelon.harbor.game.CombatTower;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * DALLE DE LA TOUR — le mobilier de la {@link CombatTower}.
 *
 * <p>Deux exemplaires sont enregistrés à partir de cette même classe :
 * <ul>
 *   <li><b>Porte de la Tour</b> ({@code exit = false}) : posée par le système à
 *       la fin d'un étage, c'est l'ESCALIER vers l'étage suivant. Hors run elle
 *       est purement décorative — l'ENTRÉE passe par {@code /tour} (écran) ;
 *       le bloc reste enregistré pour ne pas casser les mondes existants.</li>
 *   <li><b>Sortie de la Tour</b> ({@code exit = true}) : encaisse le butin
 *       accumulé et renvoie le joueur d'où il vient.</li>
 * </ul>
 *
 * <p>Le déclenchement passe par {@link #onSteppedOn} (marcher dessus) ET par
 * {@link #onUse} (clic droit) : dans le feu de l'action, marcher suffit ; hors
 * combat, le clic droit évite les départs accidentels au bord de la dalle.
 */
public class TowerPadBlock extends Block {

    private final boolean exit;

    public TowerPadBlock(Settings settings, boolean exit) {
        super(settings);
        this.exit = exit;
    }

    public boolean isExit() { return exit; }

    @Override
    public void onSteppedOn(World world, BlockPos pos, BlockState state, Entity entity) {
        if (!world.isClient && entity instanceof ServerPlayerEntity pl) {
            CombatTower.onPad(pl, pos, exit, true);
        }
        super.onSteppedOn(world, pos, state, entity);
    }

    @Override
    protected ActionResult onUse(BlockState state, World world, BlockPos pos,
                                 PlayerEntity player, BlockHitResult hit) {
        if (!world.isClient && player instanceof ServerPlayerEntity pl) {
            CombatTower.onPad(pl, pos, exit, false);
        }
        return ActionResult.SUCCESS;
    }
}
